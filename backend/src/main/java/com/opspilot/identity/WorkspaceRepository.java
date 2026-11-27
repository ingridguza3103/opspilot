package com.opspilot.identity;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.UUID;
import java.util.List;

public interface WorkspaceRepository extends JpaRepository<Workspace, UUID> {
    List<Workspace> findByCreatedBy(UUID createdBy);
}
