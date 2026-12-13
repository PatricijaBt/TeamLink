package com.fabula.api.seed;

import com.fabula.api.auth.AuthContext;
import com.fabula.api.auth.AuthDtos.RegisterWorkspaceRequest;
import com.fabula.api.auth.AuthService;
import com.fabula.api.auth.ClientType;
import com.fabula.api.auth.SessionResolver;
import com.fabula.api.channel.ChannelDtos.CreateChannel;
import com.fabula.api.channel.ChannelMemberService;
import com.fabula.api.channel.ChannelService;
import com.fabula.api.channel.ChannelVisibility;
import com.fabula.api.invitation.InvitationService;
import com.fabula.api.message.MessageDto;
import com.fabula.api.message.MessageService;
import com.fabula.api.user.UserRepository;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Demo data for local testing: {@code ./gradlew :api:bootRun --args='--spring.profiles.active=seed'}.
 * Creates the "Fabula Demo" workspace once; running it again changes nothing.
 * Everything goes through the normal services, so the data follows every business rule.
 */
@Component
@Profile("seed")
public class DemoSeeder implements ApplicationRunner {
    public static final String PASSWORD = "Password123";
    public static final String ADMIN_EMAIL = "admin@fabula.demo";
    private static final Logger log = LoggerFactory.getLogger(DemoSeeder.class);

    private final AuthService auth;
    private final SessionResolver sessions;
    private final InvitationService invitations;
    private final ChannelService channels;
    private final ChannelMemberService members;
    private final MessageService messages;
    private final UserRepository users;

    public DemoSeeder(AuthService auth, SessionResolver sessions, InvitationService invitations, ChannelService channels,
            ChannelMemberService members, MessageService messages, UserRepository users) {
        this.auth = auth;
        this.sessions = sessions;
        this.invitations = invitations;
        this.channels = channels;
        this.members = members;
        this.messages = messages;
        this.users = users;
    }

    private AuthContext ctx(String token) {
        return sessions.resolve(token).orElseThrow();
    }

    private AuthContext join(UUID workspaceId, AuthContext admin, String email, String name) {
        String token = invitations.create(workspaceId, admin.userId(), email).token();
        return ctx(invitations.accept(token, name, PASSWORD, ClientType.WEB).token());
    }

    private MessageDto say(AuthContext who, UUID channelId, String body) {
        return messages.send(who, channelId, UUID.randomUUID(), body).message();
    }

    private static String mention(AuthContext who) {
        return "<@" + who.userId() + ">";
    }

    @Override
    public void run(ApplicationArguments args) {
        if (users.findByEmail(ADMIN_EMAIL).isPresent()) {
            log.info("Demo data already present (login {} / {})", ADMIN_EMAIL, PASSWORD);
            return;
        }
        AuthContext ada = ctx(auth.registerWorkspace(
                new RegisterWorkspaceRequest("Fabula Demo", ADMIN_EMAIL, "Ada Admin", PASSWORD, ClientType.WEB)).token());
        UUID ws = ada.workspaceId();
        AuthContext alice = join(ws, ada, "alice@fabula.demo", "Alice Anderson");
        AuthContext bob = join(ws, ada, "bob@fabula.demo", "Bob Brown");
        AuthContext carol = join(ws, ada, "carol@fabula.demo", "Carol Clark");

        UUID general = channels.create(ada, new CreateChannel("general", "Company-wide announcements", ChannelVisibility.PUBLIC)).id();
        for (AuthContext u : new AuthContext[] {alice, bob, carol}) channels.join(u, general);
        MessageDto welcome = say(ada, general, "Welcome to Fabula! Please read the pinned messages.");
        messages.setPinned(ada, general, welcome.id(), true);
        say(alice, general, "Hi everyone 👋");
        say(bob, general, "Hello! " + mention(alice) + " can you share the project plan?");
        say(alice, general, "Sure, I'll post it in #project-x.");
        MessageDto oops = say(carol, general, "Oops, wrong channel");
        messages.delete(carol, general, oops.id());

        UUID random = channels.create(alice, new CreateChannel("random", "Off-topic chat", ChannelVisibility.PUBLIC)).id();
        channels.join(bob, random);
        say(alice, random, "Anyone up for lunch?");
        MessageDto edited = say(bob, random, "Count me in at 12");
        messages.edit(bob, random, edited.id(), "Count me in at 12:30");

        UUID projectX = channels.create(bob, new CreateChannel("project-x", "Private project channel", ChannelVisibility.PRIVATE)).id();
        members.add(bob, projectX, alice.userId());
        say(bob, projectX, "Kick-off on Monday at 10:00.");
        say(alice, projectX, "Here is the plan: design in week 1, build in weeks 2–4.");

        UUID oldNews = channels.create(carol, new CreateChannel("old-news", "Archived example", ChannelVisibility.PUBLIC)).id();
        say(carol, oldNews, "This channel is archived and read-only.");
        channels.setArchived(carol, oldNews, true);

        log.info("Demo workspace created. Log in with {} (administrator), alice@fabula.demo, bob@fabula.demo or "
                + "carol@fabula.demo; password {}", ADMIN_EMAIL, PASSWORD);
    }
}
