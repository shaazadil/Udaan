package com.udaan.doubts.repository;

import com.udaan.doubts.entity.DoubtMessage;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface DoubtMessageRepository extends JpaRepository<DoubtMessage, Long> {
    List<DoubtMessage> findBySessionIdOrderByCreatedAtAscIdAsc(Long sessionId);
}
