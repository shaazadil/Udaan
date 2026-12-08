package com.udaan.doubts.service;

import com.udaan.ai.client.GroqClient;
import com.udaan.career.entity.Job;
import com.udaan.career.entity.JobRequirement;
import com.udaan.career.repository.JobRepository;
import com.udaan.career.repository.JobRequirementRepository;
import com.udaan.doubts.dto.DoubtDtos.*;
import com.udaan.doubts.entity.DoubtMessage;
import com.udaan.doubts.entity.DoubtSession;
import com.udaan.doubts.repository.DoubtMessageRepository;
import com.udaan.doubts.repository.DoubtSessionRepository;
import com.udaan.profile.entity.User;
import com.udaan.profile.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Service
public class DoubtService {

    private final DoubtSessionRepository sessionRepository;
    private final DoubtMessageRepository messageRepository;
    private final UserRepository userRepository;
    private final JobRepository jobRepository;
    private final JobRequirementRepository jobRequirementRepository;
    private final GroqClient groqClient;

    public DoubtService(DoubtSessionRepository sessionRepository,
                        DoubtMessageRepository messageRepository,
                        UserRepository userRepository,
                        JobRepository jobRepository,
                        JobRequirementRepository jobRequirementRepository,
                        GroqClient groqClient) {
        this.sessionRepository = sessionRepository;
        this.messageRepository = messageRepository;
        this.userRepository = userRepository;
        this.jobRepository = jobRepository;
        this.jobRequirementRepository = jobRequirementRepository;
        this.groqClient = groqClient;
    }

    public List<DoubtSessionDto> getUserSessions(Long userId) {
        List<DoubtSession> sessions = sessionRepository.findByUserIdOrderByUpdatedAtDesc(userId);
        List<DoubtSessionDto> result = new ArrayList<>();
        for (DoubtSession s : sessions) {
            result.add(mapSessionDto(s, false));
        }
        return result;
    }

    public DoubtSessionDto getSessionById(Long sessionId) {
        DoubtSession session = sessionRepository.findById(sessionId)
                .orElseThrow(() -> new IllegalArgumentException("Doubt session not found: " + sessionId));
        return mapSessionDto(session, true);
    }

    @Transactional
    public void deleteSession(Long sessionId) {
        sessionRepository.deleteById(sessionId);
    }

    @Transactional
    public DoubtReplyResponse askDoubt(Long userId, AskDoubtRequest req) {
        if (req.getQuestion() == null || req.getQuestion().trim().isEmpty()) {
            throw new IllegalArgumentException("Please enter your doubt or question.");
        }

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("User not found: " + userId));

        String cleanQuestion = req.getQuestion().trim();
        String requestedRole = req.getTargetRole() != null && !req.getTargetRole().isBlank()
                ? truncate(req.getTargetRole().trim(), 145)
                : (user.getTargetRole() != null && !user.getTargetRole().isBlank()
                    ? truncate(user.getTargetRole().trim(), 145)
                    : "Target Profession");
        String requestedTopic = req.getTopic() != null && !req.getTopic().isBlank()
                ? truncate(req.getTopic().trim(), 145)
                : null;

        DoubtSession session;
        if (req.getSessionId() != null) {
            session = sessionRepository.findById(req.getSessionId())
                    .orElseThrow(() -> new IllegalArgumentException("Doubt session not found: " + req.getSessionId()));
            if (!requestedRole.isBlank() && (session.getTargetRole() == null || !session.getTargetRole().equals(requestedRole))) {
                session.setTargetRole(requestedRole);
            }
            if (requestedTopic != null) {
                session.setTopic(requestedTopic);
            }
        } else {
            session = new DoubtSession();
            session.setUser(user);
            session.setTargetRole(requestedRole);
            session.setTopic(requestedTopic != null ? requestedTopic : "General Doubt");
            String autoTitle = requestedTopic != null
                    ? requestedTopic + " (" + requestedRole + ")"
                    : cleanQuestion;
            session.setTitle(truncate(autoTitle, 190));
            session = sessionRepository.save(session);
        }

        String activeTopic = requestedTopic != null ? requestedTopic : session.getTopic();

        // Persist user message immediately
        DoubtMessage userMsg = new DoubtMessage(session, DoubtMessage.SenderRole.USER, cleanQuestion, activeTopic);
        userMsg = messageRepository.save(userMsg);

        // Gather user's target job & required skills context from MySQL
        String jobContext = buildTargetJobContext(userId, session.getTargetRole());
        String threadContext = buildRecentThreadContext(session.getId(), userMsg.getId());

        String sysPrompt = "You are Udaan AI Doubt-Solving Mentor—an expert, patient subject-matter coach across ALL professions and industries.\n" +
                "The candidate is seeking the role: '" + session.getTargetRole() + "' and has a doubt about topic/skill: '" + (activeTopic != null ? activeTopic : "Job Skills") + "'.\n\n" +
                "FORMATTING RULES (CRITICAL FOR CLEAN, SPACED READABILITY):\n" +
                "1. Always use clean, well-spaced sections separated by blank lines.\n" +
                "2. Keep paragraphs short (2-3 sentences max) so nothing looks cramped.\n" +
                "3. Organize explanations cleanly with plain section headers and numbered/bulleted steps like:\n" +
                "   Core Concept\n" +
                "   <brief intuitive explanation>\n\n" +
                "   Step-by-Step Breakdown\n" +
                "   1. ...\n" +
                "   2. ...\n\n" +
                "   Practical Example\n" +
                "   <concrete real-world example relevant to '" + session.getTargetRole() + "'>\n\n" +
                "   Key Takeaway for Your Target Role\n" +
                "   • <1-2 takeaways>\n" +
                "4. Do NOT wrap text in messy raw Markdown asterisks (**), hash headers (###), or code fences unless writing an actual short code/formula snippet.\n" +
                "5. Directly solve their doubt with clarity and zero fluff.";

        StringBuilder userPrompt = new StringBuilder();
        if (!jobContext.isBlank()) {
            userPrompt.append("Candidate's Target Job & Required Skills in Database:\n").append(jobContext).append("\n\n");
        }
        if (!threadContext.isBlank()) {
            userPrompt.append("Previous Messages in This Doubt Thread:\n").append(threadContext).append("\n\n");
        }
        userPrompt.append("Topic / Subject: ").append(activeTopic != null ? activeTopic : "General").append("\n");
        userPrompt.append("Candidate's Doubt:\n").append(cleanQuestion);

        String aiAnswer = groqClient.generateChatCompletion(sysPrompt, userPrompt.toString(), "DOUBTS", "DOUBT_SOLVING", user);
        if (aiAnswer == null || aiAnswer.isBlank()) {
            aiAnswer = buildFallbackAnswer(session.getTargetRole(), activeTopic, cleanQuestion);
        } else {
            aiAnswer = normalizeCleanSpacing(aiAnswer);
        }

        DoubtMessage assistantMsg = new DoubtMessage(session, DoubtMessage.SenderRole.ASSISTANT, aiAnswer, activeTopic);
        assistantMsg = messageRepository.save(assistantMsg);

        session.setUpdatedAt(LocalDateTime.now());
        sessionRepository.save(session);

        DoubtReplyResponse reply = new DoubtReplyResponse();
        reply.setSession(mapSessionDto(session, true));
        reply.setUserMessage(mapMessageDto(userMsg));
        reply.setAssistantMessage(mapMessageDto(assistantMsg));
        return reply;
    }

    private String buildTargetJobContext(Long userId, String targetRole) {
        List<Job> jobs = jobRepository.findByUserIdOrderByCreatedAtDesc(userId);
        if (jobs.isEmpty()) return "";
        Job latestJob = jobs.get(0);
        List<JobRequirement> reqs = jobRequirementRepository.findByJobId(latestJob.getId());
        StringBuilder sb = new StringBuilder();
        sb.append("Target Job: ").append(latestJob.getJobTitle()).append(" at ").append(latestJob.getCompanyName()).append("\n");
        if (!reqs.isEmpty()) {
            sb.append("Required Skills / Qualifications: ");
            List<String> labels = new ArrayList<>();
            for (JobRequirement jr : reqs) {
                labels.add(jr.getRequirementText() != null ? jr.getRequirementText()
                        : (jr.getSkill() != null ? jr.getSkill().getName() : ""));
            }
            sb.append(String.join(", ", labels));
        }
        return sb.toString();
    }

    private String buildRecentThreadContext(Long sessionId, Long excludeMessageId) {
        List<DoubtMessage> msgs = messageRepository.findBySessionIdOrderByCreatedAtAscIdAsc(sessionId);
        if (msgs.isEmpty()) return "";
        int start = Math.max(0, msgs.size() - 9);
        StringBuilder sb = new StringBuilder();
        for (int i = start; i < msgs.size(); i++) {
            DoubtMessage m = msgs.get(i);
            if (m.getId().equals(excludeMessageId)) continue;
            sb.append(m.getSenderRole() == DoubtMessage.SenderRole.USER ? "Candidate: " : "Mentor: ")
                    .append(m.getContent()).append("\n\n");
        }
        return sb.toString().trim();
    }

    private String normalizeCleanSpacing(String raw) {
        String cleaned = raw.replace("\r\n", "\n")
                .replaceAll("(?m)^#{1,6}\\s*", "")
                .replace("**", "")
                .replaceAll("\n{3,}", "\n\n")
                .trim();
        return cleaned;
    }

    private String buildFallbackAnswer(String role, String topic, String question) {
        String subject = (topic != null && !topic.isBlank()) ? topic : "this topic";
        return "Core Concept\n" +
                "Your question touches an essential competency in " + subject + " for " + role + ".\n\n" +
                "How to Approach This Doubt\n" +
                "1. Break \"" + question + "\" down into the underlying principles, rules, or tools involved in " + subject + ".\n" +
                "2. Connect how those principles are applied in real day-to-day workflows for a " + role + ".\n" +
                "3. Practice applying it with a concrete case example and verify common edge cases.\n\n" +
                "Key Takeaway\n" +
                "• The AI mentor service is temporarily unreachable, so please retry shortly for a complete AI-generated walkthrough.";
    }

    private DoubtSessionDto mapSessionDto(DoubtSession s, boolean includeMessages) {
        DoubtSessionDto dto = new DoubtSessionDto();
        dto.setId(s.getId());
        dto.setTitle(s.getTitle());
        dto.setTargetRole(s.getTargetRole());
        dto.setTopic(s.getTopic());
        dto.setCreatedAt(s.getCreatedAt() != null ? s.getCreatedAt().toString() : null);
        dto.setUpdatedAt(s.getUpdatedAt() != null ? s.getUpdatedAt().toString() : null);

        List<DoubtMessage> msgs = messageRepository.findBySessionIdOrderByCreatedAtAscIdAsc(s.getId());
        dto.setMessageCount(msgs.size());
        if (includeMessages) {
            List<DoubtMessageDto> msgDtos = new ArrayList<>();
            for (DoubtMessage m : msgs) {
                msgDtos.add(mapMessageDto(m));
            }
            dto.setMessages(msgDtos);
        }
        return dto;
    }

    private DoubtMessageDto mapMessageDto(DoubtMessage m) {
        DoubtMessageDto dto = new DoubtMessageDto();
        dto.setId(m.getId());
        dto.setSenderRole(m.getSenderRole().name());
        dto.setContent(m.getContent());
        dto.setTopic(m.getTopic());
        dto.setCreatedAt(m.getCreatedAt() != null ? m.getCreatedAt().toString() : null);
        return dto;
    }

    private String truncate(String val, int maxLen) {
        if (val == null) return "";
        String t = val.trim();
        return t.length() <= maxLen ? t : t.substring(0, maxLen - 3) + "...";
    }
}
