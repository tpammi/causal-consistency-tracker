package io.causal.collector.repository;

import io.causal.collector.model.CausalEventEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface CausalEventRepository extends JpaRepository<CausalEventEntity, String> {

    List<CausalEventEntity> findByTraceIdOrderByWallClockTimeAsc(String traceId);

    List<CausalEventEntity> findByServiceIdOrderByWallClockTimeDesc(String serviceId);

    @Query("SELECT DISTINCT e.traceId FROM CausalEventEntity e ORDER BY e.traceId")
    List<String> findDistinctTraceIds();

    long countByTraceId(String traceId);
}
