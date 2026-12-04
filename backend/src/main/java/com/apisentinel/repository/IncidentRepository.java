package com.apisentinel.repository;

import com.apisentinel.entity.Incident;
import com.apisentinel.enums.IncidentStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface IncidentRepository extends JpaRepository<Incident, UUID>, JpaSpecificationExecutor<Incident> {

    /**
     * Locks the newest open incident while the monitoring transaction updates it. The endpoint row
     * is already locked by {@code MonitoringPersistenceService}, and this second lock prevents two
     * overlapping failure processors from both seeing "no open incident" and creating duplicates.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Incident> findFirstByEndpointIdAndStatusInOrderByStartedAtDesc(
            UUID endpointId, Collection<IncidentStatus> statuses);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    List<Incident> findByEndpointIdAndStatusInOrderByStartedAtDesc(
            UUID endpointId, Collection<IncidentStatus> statuses);

    long countByStatus(IncidentStatus status);

    long countByStatusNot(IncidentStatus status);

    long countByEndpointId(UUID endpointId);

    long countByEndpointIdAndStatus(UUID endpointId, IncidentStatus status);

    long countByEndpointIdAndStatusNot(UUID endpointId, IncidentStatus status);

    long countByStatusIn(Collection<IncidentStatus> statuses);

    @EntityGraph(attributePaths = {"endpoint", "events"})
    @Query("select distinct i from Incident i order by i.startedAt desc")
    List<Incident> findAllDetailed();

    @EntityGraph(attributePaths = {"endpoint", "events"})
    @Query("select distinct i from Incident i where i.id = :id")
    Optional<Incident> findDetailedById(@Param("id") UUID id);

    @Query("select i from Incident i where i.startedAt <= :to and (i.resolvedAt is null or i.resolvedAt >= :from) "
            + "and i.endpoint.deletedAt is null")
    List<Incident> findOverlapping(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Query("select i from Incident i where i.endpoint.id = :endpointId and i.startedAt <= :to "
            + "and (i.resolvedAt is null or i.resolvedAt >= :from) and i.endpoint.deletedAt is null")
    List<Incident> findOverlappingForEndpoint(
            @Param("endpointId") UUID endpointId,
            @Param("from") LocalDateTime from,
            @Param("to") LocalDateTime to);
}
