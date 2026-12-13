package com.fabula.api.channel;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ChannelMembershipRepository extends JpaRepository<ChannelMembership, UUID> {
}
