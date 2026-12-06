package com.isaacggr.goldforge.repository;

import com.isaacggr.goldforge.domain.entity.CronEmailDispatch;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;

public interface CronEmailDispatchRepository extends JpaRepository<CronEmailDispatch, String> {

    @Modifying
    @Query("DELETE FROM CronEmailDispatch d WHERE d.sentAt < :cutoff")
    int deleteBySentAtBefore(@Param("cutoff") LocalDateTime cutoff);
}
