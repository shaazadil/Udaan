package com.udaan.doubts.repository;

import com.udaan.doubts.entity.DoubtSession;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface DoubtSessionRepository extends JpaRepository<DoubtSession, Long> {
    List<DoubtSession> findByUserIdOrderByUpdatedAtDesc(Long userId);
}
