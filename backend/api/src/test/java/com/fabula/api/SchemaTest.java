package com.fabula.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fabula.api.channel.Channel;
import com.fabula.api.channel.ChannelRepository;
import com.fabula.api.channel.ChannelVisibility;
import com.fabula.api.message.Message;
import com.fabula.api.message.MessageRepository;
import com.fabula.api.support.IntegrationTest;
import com.fabula.api.user.User;
import com.fabula.api.user.UserRepository;
import com.fabula.api.workspace.Workspace;
import com.fabula.api.workspace.WorkspaceRepository;
import com.fabula.api.workspace.WorkspaceSettings;
import com.fabula.api.workspace.WorkspaceSettingsRepository;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;

/** Database constraints from the data model (section 6.5). */
class SchemaTest extends IntegrationTest {
    @Autowired UserRepository users;
    @Autowired WorkspaceRepository workspaces;
    @Autowired WorkspaceSettingsRepository settings;
    @Autowired ChannelRepository channels;
    @Autowired MessageRepository messages;

    User user(String email) {
        User u = new User();
        u.setEmail(email);
        u.setDisplayName("U");
        u.setPasswordHash("h");
        return users.saveAndFlush(u);
    }

    Workspace workspace(User owner) {
        Workspace w = new Workspace();
        w.setName("W");
        w.setCreatedByUserId(owner.getId());
        return workspaces.saveAndFlush(w);
    }

    Channel channel(Workspace w, User u, String name) {
        Channel c = new Channel();
        c.setWorkspaceId(w.getId());
        c.setCreatedByUserId(u.getId());
        c.setName(name);
        c.setVisibility(ChannelVisibility.PUBLIC);
        return channels.saveAndFlush(c);
    }

    @Test
    void channelNamesAreUniqueCaseInsensitiveAmongNonDeleted() {
        User u = user("a@x.io");
        Workspace w = workspace(u);
        Channel general = channel(w, u, "General");
        assertThatThrownBy(() -> channel(w, u, "general")).isInstanceOf(DataIntegrityViolationException.class);
        general.setDeletedAt(Instant.now());
        channels.saveAndFlush(general);
        assertThat(channel(w, u, "GENERAL").getId()).isNotNull();
    }

    @Test
    void retriedMessageWithSameClientIdIsRejectedAndSeqIncreases() {
        User u = user("b@x.io");
        Channel c = channel(workspace(u), u, "c");
        UUID clientId = UUID.randomUUID();
        Message a = newMessage(c, u, clientId);
        messages.saveAndFlush(a);
        assertThatThrownBy(() -> messages.saveAndFlush(newMessage(c, u, clientId)))
                .isInstanceOf(DataIntegrityViolationException.class);
        Message b = messages.saveAndFlush(newMessage(c, u, UUID.randomUUID()));
        assertThat(b.getSeq()).isGreaterThan(messages.findById(a.getId()).orElseThrow().getSeq());
    }

    private Message newMessage(Channel c, User u, UUID clientId) {
        Message m = new Message();
        m.setChannelId(c.getId());
        m.setAuthorUserId(u.getId());
        m.setClientMessageId(clientId);
        m.setBody("hi");
        return m;
    }

    @Test
    void auditRetentionMustBeBetween30And3650Days() {
        Workspace w = workspace(user("c@x.io"));
        WorkspaceSettings s = new WorkspaceSettings();
        s.setWorkspaceId(w.getId());
        s.setAuditRetentionDays(10);
        assertThatThrownBy(() -> settings.saveAndFlush(s)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void emailsAreGloballyUnique() {
        user("d@x.io");
        assertThatThrownBy(() -> user("d@x.io")).isInstanceOf(DataIntegrityViolationException.class);
    }
}
