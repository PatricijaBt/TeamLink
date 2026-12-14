package com.fabula.api.message;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Resolves mentioned user ids to names, for message objects, search snippets and the audit log. */
@Component
public class MentionResolver {
    private static final Pattern MENTION = Pattern.compile(
            "<@([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})>");

    private final JdbcClient jdbc;

    public MentionResolver(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** The ids of the <@userId> tokens in the body, in order of first appearance. */
    public static List<UUID> parseMentions(String body) {
        Set<UUID> ids = new LinkedHashSet<>();
        Matcher m = MENTION.matcher(body);
        while (m.find()) ids.add(UUID.fromString(m.group(1)));
        return List.copyOf(ids);
    }

    /** Name and deactivated flag of each given user in the workspace; unknown ids are left out. */
    public Map<UUID, MessageDto.Mention> resolve(UUID workspaceId, Collection<UUID> userIds) {
        if (userIds.isEmpty()) return Map.of();
        return jdbc.sql("""
                SELECT u.id, u.display_name, COALESCE(wm.status = 'DEACTIVATED', FALSE)
                FROM app_user u
                LEFT JOIN workspace_membership wm ON wm.user_id = u.id AND wm.workspace_id = :workspaceId
                WHERE u.id IN (:ids)""")
                .param("workspaceId", workspaceId)
                .param("ids", List.copyOf(userIds))
                .query((rs, i) -> new MessageDto.Mention(rs.getObject(1, UUID.class), rs.getString(2), rs.getBoolean(3)))
                .list().stream()
                .collect(Collectors.toMap(MessageDto.Mention::id, Function.identity()));
    }

    /** The resolved mentions of the given ids, in the given order; ids that did not resolve are left out. */
    public static List<MessageDto.Mention> mentionsInOrder(Map<UUID, MessageDto.Mention> resolved, List<UUID> ids) {
        return ids.stream().map(resolved::get).filter(Objects::nonNull).toList();
    }

    /** The body with every resolvable <@id> token replaced by @DisplayName. */
    public static String render(String body, Map<UUID, MessageDto.Mention> resolved) {
        Matcher m = MENTION.matcher(body);
        return m.replaceAll(r -> {
            MessageDto.Mention mention = resolved.get(UUID.fromString(r.group(1)));
            return Matcher.quoteReplacement(mention == null ? r.group() : "@" + mention.displayName());
        });
    }
}
