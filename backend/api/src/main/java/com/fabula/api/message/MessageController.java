package com.fabula.api.message;

import com.fabula.api.auth.CurrentUser;
import com.fabula.api.message.MessageDtos.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/channels/{channelId}")
@Tag(name = "Messages")
public class MessageController {
    private final MessageService messages;

    public MessageController(MessageService messages) {
        this.messages = messages;
    }

    @PostMapping("/messages")
    @Operation(summary = "Send a message (FR-MSG-01)",
            description = "201 for a new message; 200 with the stored message when the same clientMessageId was already sent "
                    + "(a retried send is stored only once).")
    public ResponseEntity<MessageDto> send(@PathVariable UUID workspaceId, @PathVariable UUID channelId,
            @Valid @RequestBody SendMessage req) {
        var r = messages.send(CurrentUser.get(), channelId, req.clientMessageId(), req.body());
        return ResponseEntity.status(r.created() ? HttpStatus.CREATED : HttpStatus.OK).body(r.message());
    }

    @GetMapping("/messages")
    @Operation(summary = "Message history, oldest first within a page (FR-MSG-03)",
            description = "No cursor: the latest `limit` (default 50) messages. `before`: older messages (scrolling up). "
                    + "`after`: newer messages (fill the gap after reconnecting). `around`: a page centred on a message "
                    + "(open a search result or pinned message). Use one of before/after/around.")
    public MessagePage list(@PathVariable UUID workspaceId, @PathVariable UUID channelId,
            @RequestParam(required = false) UUID before, @RequestParam(required = false) UUID after,
            @RequestParam(required = false) UUID around, @RequestParam(required = false) Integer limit) {
        return messages.list(CurrentUser.get(), channelId, before, after, around, limit);
    }

    @GetMapping("/messages/{messageId}")
    @Operation(summary = "One message")
    public MessageDto get(@PathVariable UUID workspaceId, @PathVariable UUID channelId, @PathVariable UUID messageId) {
        return messages.get(CurrentUser.get(), channelId, messageId);
    }

    @PatchMapping("/messages/{messageId}")
    @Operation(summary = "Edit your own message (FR-MSG-04)")
    public MessageDto edit(@PathVariable UUID workspaceId, @PathVariable UUID channelId, @PathVariable UUID messageId,
            @Valid @RequestBody EditMessage req) {
        return messages.edit(CurrentUser.get(), channelId, messageId, req.body());
    }

    @DeleteMapping("/messages/{messageId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Delete your own message, or any message as Channel Manager / administrator (FR-MSG-05)")
    public void delete(@PathVariable UUID workspaceId, @PathVariable UUID channelId, @PathVariable UUID messageId) {
        messages.delete(CurrentUser.get(), channelId, messageId);
    }

    @GetMapping("/pins")
    @Operation(summary = "Pinned messages, most recently pinned first (FR-MSG-06)")
    public MessageList pins(@PathVariable UUID workspaceId, @PathVariable UUID channelId) {
        return messages.pinned(CurrentUser.get(), channelId);
    }

    @PutMapping("/messages/{messageId}/pin")
    @Operation(summary = "Pin a message (Channel Manager / administrator; at most 50 per channel)")
    public MessageDto pin(@PathVariable UUID workspaceId, @PathVariable UUID channelId, @PathVariable UUID messageId) {
        return messages.setPinned(CurrentUser.get(), channelId, messageId, true);
    }

    @DeleteMapping("/messages/{messageId}/pin")
    @Operation(summary = "Unpin a message (Channel Manager / administrator)")
    public MessageDto unpin(@PathVariable UUID workspaceId, @PathVariable UUID channelId, @PathVariable UUID messageId) {
        return messages.setPinned(CurrentUser.get(), channelId, messageId, false);
    }
}
