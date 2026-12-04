package com.apisentinel.repository;

import com.apisentinel.entity.ApiEndpoint;
import com.apisentinel.enums.HttpMethod;
import com.apisentinel.enums.MonitorStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ApiEndpointRepository extends JpaRepository<ApiEndpoint, UUID> {

    Optional<ApiEndpoint> findByIdAndDeletedAtIsNull(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from ApiEndpoint e where e.id = :id")
    Optional<ApiEndpoint> findByIdForUpdate(@Param("id") UUID id);

    Optional<ApiEndpoint> findByIdAndDeletedAtIsNullAndEnabledTrue(UUID id);

    boolean existsByUrlAndMethodAndDeletedAtIsNull(String url, HttpMethod method);

    boolean existsByUrlAndMethodAndDeletedAtIsNullAndIdNot(String url, HttpMethod method, UUID id);

    List<ApiEndpoint> findAllByDeletedAtIsNullOrderByCreatedAtDesc();

    List<ApiEndpoint> findAllByDeletedAtIsNullAndEnabledTrue();

    long countByDeletedAtIsNull();

    long countByDeletedAtIsNullAndEnabledTrue();

    long countByDeletedAtIsNullAndEnabledFalse();

    long countByDeletedAtIsNullAndLastStatus(MonitorStatus status);
}
