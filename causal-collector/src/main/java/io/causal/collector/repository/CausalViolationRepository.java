package io.causal.collector.repository;

import io.causal.collector.model.CausalViolationEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface CausalViolationRepository extends JpaRepository<CausalViolationEntity, String> {

    List<CausalViolationEntity> findByTraceIdOrderByDetectedAtDesc(String traceId);

    List<CausalViolationEntity> findAllByOrderByDetectedAtDesc();

    long countByTraceId(String traceId);
}
