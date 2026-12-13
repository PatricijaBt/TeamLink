package com.fabula.api.channel;

import com.fabula.api.auth.CurrentUser;
import com.fabula.api.channel.ChannelDtos.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/channels")
@Tag(name = "Channels")
public class ChannelController {
    private final ChannelService channels;
    private final UnreadService unread;

    public ChannelController(ChannelService channels, UnreadService unread) {
        this.channels = channels;
        this.unread = unread;
    }

    public record MarkRead(@jakarta.validation.constraints.NotNull UUID messageId) {}

    @PostMapping("/{channelId}/read")
    @Operation(summary = "Mark the channel as read up to a message (FR-NOT-01)",
            description = "Call when the user has the channel open and sees the newest message. The read position is stored "
                    + "on the server, shared by all devices, and never moves backwards.")
    public UnreadService.ReadResult markRead(@PathVariable UUID workspaceId, @PathVariable UUID channelId,
            @Valid @RequestBody MarkRead req) {
        return unread.markRead(CurrentUser.get(), channelId, req.messageId());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create a channel; you become its Channel Manager (FR-CH-01)")
    public ChannelDto create(@PathVariable UUID workspaceId, @Valid @RequestBody CreateChannel req) {
        return channels.create(CurrentUser.get(), req);
    }

    @GetMapping
    @Operation(summary = "My channels for the sidebar, alphabetical; archived ones in a separate list (FR-CH-03)")
    public MyChannels mine(@PathVariable UUID workspaceId) {
        return channels.mine(CurrentUser.get());
    }

    @GetMapping("/browse")
    @Operation(summary = "Browse non-archived public channels, optionally searching by name (FR-CH-03)")
    public ChannelList browse(@PathVariable UUID workspaceId, @RequestParam(required = false) String q) {
        return channels.browse(CurrentUser.get(), q);
    }

    @GetMapping("/{channelId}")
    @Operation(summary = "Channel details")
    public ChannelDto get(@PathVariable UUID workspaceId, @PathVariable UUID channelId) {
        return channels.get(CurrentUser.get(), channelId);
    }

    @PatchMapping("/{channelId}")
    @Operation(summary = "Change name and/or description (Channel Manager or administrator) (FR-CH-07)")
    public ChannelDto edit(@PathVariable UUID workspaceId, @PathVariable UUID channelId, @Valid @RequestBody EditChannel req) {
        return channels.edit(CurrentUser.get(), channelId, req);
    }

    @PostMapping("/{channelId}/join")
    @Operation(summary = "Join a public channel; its full history becomes readable (FR-CH-03)")
    public ChannelDto join(@PathVariable UUID workspaceId, @PathVariable UUID channelId) {
        return channels.join(CurrentUser.get(), channelId);
    }

    @PostMapping("/{channelId}/leave")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Leave a channel; the last Channel Manager must assign a replacement first (FR-CH-04)")
    public void leave(@PathVariable UUID workspaceId, @PathVariable UUID channelId) {
        channels.leave(CurrentUser.get(), channelId);
    }

    @PostMapping("/{channelId}/archive")
    @Operation(summary = "Archive: the channel becomes read-only (FR-CH-08)")
    public ChannelDto archive(@PathVariable UUID workspaceId, @PathVariable UUID channelId) {
        return channels.setArchived(CurrentUser.get(), channelId, true);
    }

    @PostMapping("/{channelId}/restore")
    @Operation(summary = "Restore an archived channel (FR-CH-08)")
    public ChannelDto restore(@PathVariable UUID workspaceId, @PathVariable UUID channelId) {
        return channels.setArchived(CurrentUser.get(), channelId, false);
    }

    @DeleteMapping("/{channelId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Delete a channel after typing its exact name to confirm (FR-CH-09)")
    public void delete(@PathVariable UUID workspaceId, @PathVariable UUID channelId, @Valid @RequestBody DeleteChannel req) {
        channels.delete(CurrentUser.get(), channelId, req.confirmName());
    }
}
