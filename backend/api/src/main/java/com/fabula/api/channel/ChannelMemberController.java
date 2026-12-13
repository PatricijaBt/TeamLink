package com.fabula.api.channel;

import com.fabula.api.auth.CurrentUser;
import com.fabula.api.channel.ChannelMemberService.Candidate;
import com.fabula.api.channel.ChannelMemberService.Member;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/channels/{channelId}")
@Tag(name = "Channel members")
public class ChannelMemberController {
    private final ChannelMemberService members;

    public ChannelMemberController(ChannelMemberService members) {
        this.members = members;
    }

    public record Items<T>(List<T> items) {}

    public record AddMember(@NotNull UUID userId) {}

    public record SetRole(@NotNull ChannelRole role) {}

    @GetMapping("/members")
    @Operation(summary = "Channel members, managers first; `q` filters by name or email")
    public Items<Member> list(@PathVariable UUID workspaceId, @PathVariable UUID channelId, @RequestParam(required = false) String q) {
        return new Items<>(members.list(CurrentUser.get(), channelId, q));
    }

    @GetMapping("/member-candidates")
    @Operation(summary = "Search active workspace members who can be added, by name or email (manager/admin) (FR-CH-05)")
    public Items<Candidate> candidates(@PathVariable UUID workspaceId, @PathVariable UUID channelId, @RequestParam(required = false) String q) {
        return new Items<>(members.candidates(CurrentUser.get(), channelId, q));
    }

    @PostMapping("/members")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Add an active workspace member (manager/admin); they are notified")
    public void add(@PathVariable UUID workspaceId, @PathVariable UUID channelId, @Valid @RequestBody AddMember req) {
        members.add(CurrentUser.get(), channelId, req.userId());
    }

    @DeleteMapping("/members/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Remove a member (manager/admin). The last Channel Manager cannot be removed.")
    public void remove(@PathVariable UUID workspaceId, @PathVariable UUID channelId, @PathVariable UUID userId) {
        members.remove(CurrentUser.get(), channelId, userId);
    }

    @PatchMapping("/members/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Promote to or demote from Channel Manager (manager/admin)")
    public void setRole(@PathVariable UUID workspaceId, @PathVariable UUID channelId, @PathVariable UUID userId,
            @Valid @RequestBody SetRole req) {
        members.setRole(CurrentUser.get(), channelId, userId, req.role());
    }
}
