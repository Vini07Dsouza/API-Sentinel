package com.apisentinel.repository;

import com.apisentinel.entity.MonitoringResult;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MonitoringResultRepository extends JpaRepository<MonitoringResult, Long> {

    List<MonitoringResult> findByEndpointIdAndCheckedAtBetweenOrderByCheckedAtAsc(
            UUID endpointId, LocalDateTime from, LocalDateTime to);

    @EntityGraph(attributePaths = "endpoint")
    List<MonitoringResult> findByCheckedAtBetweenOrderByCheckedAtAsc(LocalDateTime from, LocalDateTime to);

    @EntityGraph(attributePaths = "endpoint")
    @Query("select r from MonitoringResult r where r.checkedAt between :from and :to "
            + "and r.endpoint.deletedAt is null order by r.checkedAt asc")
    List<MonitoringResult> findActiveByCheckedAtBetweenOrderByCheckedAtAsc(
            @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    Page<MonitoringResult> findByEndpointIdAndCheckedAtBetween(
            UUID endpointId, LocalDateTime from, LocalDateTime to, Pageable pageable);

    Page<MonitoringResult> findByCheckedAtBetween(
            LocalDateTime from, LocalDateTime to, Pageable pageable);

    Optional<MonitoringResult> findTopByEndpointIdOrderByCheckedAtDesc(UUID endpointId);

    long countByEndpointIdAndCheckedAtGreaterThanEqual(UUID endpointId, LocalDateTime from);

    long countByEndpointIdAndCheckedAtGreaterThanEqualAndSuccessTrue(UUID endpointId, LocalDateTime from);

    @Query("select count(r) from MonitoringResult r where r.checkedAt between :from and :to")
    long countInWindow(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Query("select count(r) from MonitoringResult r where r.checkedAt between :from and :to and r.success = true")
    long countSuccessfulInWindow(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Query("select r.endpoint.id, count(r), sum(case when r.success = true then 1 else 0 end) "
            + "from MonitoringResult r where r.checkedAt >= :from group by r.endpoint.id")
    List<Object[]> uptimeByEndpoint(@Param("from") LocalDateTime from);

    @Query("select r.statusCode, r.failureKind, count(r) from MonitoringResult r "
            + "where r.checkedAt between :from and :to and r.success = false and r.endpoint.deletedAt is null "
            + "group by r.statusCode, r.failureKind order by count(r) desc")
    List<Object[]> countFailuresByStatusCode(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Query("select r.statusCode, r.failureKind, count(r) from MonitoringResult r "
            + "where r.endpoint.id = :endpointId and r.checkedAt between :from and :to and r.success = false "
            + "group by r.statusCode, r.failureKind order by count(r) desc")
    List<Object[]> countFailuresByStatusCodeForEndpoint(
            @Param("endpointId") UUID endpointId,
            @Param("from") LocalDateTime from,
            @Param("to") LocalDateTime to);
}
