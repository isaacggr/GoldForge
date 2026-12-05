package com.isaacggr.goldforge.repository;

import com.isaacggr.goldforge.domain.entity.CronEmailDispatch;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CronEmailDispatchRepository extends JpaRepository<CronEmailDispatch, String> {
}
