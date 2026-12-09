package com.udaan.doubts.service;

import com.udaan.ai.client.GroqClient;
import com.udaan.career.entity.Job;
import com.udaan.career.entity.JobRequirement;
import com.udaan.career.entity.Resume;
import com.udaan.career.entity.ResumeAnalysis;
import com.udaan.career.repository.JobRepository;
import com.udaan.career.repository.JobRequirementRepository;
import com.udaan.career.repository.ResumeAnalysisRepository;
import com.udaan.career.repository.ResumeRepository;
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
import java.util.Optional;

@Service
public class DoubtService {

    private final DoubtSessionRepository sessionRepository;
    private final DoubtMessageRepository messageRepository;
    private final UserRepository userRepository;
    private final ResumeRepository resumeRepository;
    private final ResumeAnalysisRepository resumeAnalysisRepository;
    private final JobRepository jobRepository;
    private final JobRequirementRepository jobRequirementRepository;
    private final GroqClient groqClient;

    public DoubtService(DoubtSessionRepository sessionRepository,
                        DoubtMessageRepository messageRepository,
                        UserRepository userRepository,
                        ResumeRepository resumeRepository,
                        ResumeAnalysisRepository resumeAnalysisRepository,
                        JobRepository jobRepository,
                        JobRequirementRepository jobRequirementRepository,
                        GroqClient groqClient) {
        this.sessionRepository = sessionRepository;
        this.messageRepository = messageRepository;
        this.userRepository = userRepository;
        this.resumeRepository = resumeRepository;
        this.resumeAnalysisRepository = resumeAnalysisRepository;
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
        CandidateContext ctx = buildCandidateContext(user);

        String requestedRole = req.getTargetRole() != null && !req.getTargetRole().isBlank()
                ? truncate(req.getTargetRole().trim(), 145)
                : ctx.targetRole;
        String requestedTopic = req.getTopic() != null && !req.getTopic().isBlank()
                ? truncate(req.getTopic().trim(), 145)
                : null;

        DoubtSession session;
        if (req.getSessionId() != null) {
            session = sessionRepository.findById(req.getSessionId())
                    .orElseThrow(() -> new IllegalArgumentException("Doubt session not found: " + req.getSessionId()));
        } else {
            session = new DoubtSession();
            session.setUser(user);
            session.setTargetRole(requestedRole);
            session.setTopic(requestedTopic);
            String titleBase = cleanQuestion.length() > 65 ? cleanQuestion.substring(0, 62) + "..." : cleanQuestion;
            session.setTitle(truncate(titleBase, 190));
            session = sessionRepository.save(session);
        }

        String activeTopic = requestedTopic != null ? requestedTopic : session.getTopic();

        DoubtMessage userMsg = new DoubtMessage(session, DoubtMessage.SenderRole.USER, cleanQuestion, activeTopic);
        userMsg = messageRepository.save(userMsg);

        String threadContext = buildRecentThreadContext(session.getId(), userMsg.getId());

        String sysPrompt = "You are Udaan AI Doubt-Solving Assistant—a knowledgeable, approachable mentor who helps candidates master the exact skills and concepts needed for their target role.\n" +
                "You ALREADY have the candidate's profile, uploaded resume, target job, required skills, and identified skill gaps below—use that context automatically without asking them to repeat it.\n\n" +
                "FORMATTING & STYLE RULES:\n" +
                "1. Respond conversationally and clearly like an expert chatbot mentor.\n" +
                "2. Keep paragraphs short (2-3 sentences max) with blank lines between sections so text feels airy and easy to scan.\n" +
                "3. Structure longer explanations cleanly using plain section titles (e.g., Core Concept, Step-by-Step Explanation, Practical Example, How This Applies to Your Role) and numbered/bulleted lists.\n" +
                "4. Avoid ugly raw Markdown clutter like **bold** stars or ### hashes.\n" +
                "5. Tailor examples to the candidate's target profession (" + requestedRole + ") and background from their resume.";

        StringBuilder userPrompt = new StringBuilder();
        userPrompt.append(ctx.promptSummary).append("\n");
        if (!threadContext.isBlank()) {
            userPrompt.append("\nPrevious Conversation in This Chat:\n").append(threadContext).append("\n");
        }
        userPrompt.append("\nCandidate's Question:\n").append(cleanQuestion);

        String aiAnswer = groqClient.generateChatCompletion(sysPrompt, userPrompt.toString(), "DOUBTS", "DOUBT_SOLVING", user);
        if (aiAnswer == null || aiAnswer.isBlank()) {
            aiAnswer = buildFallbackAnswer(requestedRole, cleanQuestion);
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

    private CandidateContext buildCandidateContext(User user) {
        StringBuilder sb = new StringBuilder();
        sb.append("Candidate Name: ").append(user.getName()).append("\n");

        List<Job> jobs = jobRepository.findByUserIdOrderByCreatedAtDesc(user.getId());
        String effectiveRole = (user.getTargetRole() != null && !user.getTargetRole().isBlank())
                ? user.getTargetRole().trim()
                : (!jobs.isEmpty() ? jobs.get(0).getJobTitle() : "Target Profession");
        sb.append("Target Profession / Role: ").append(effectiveRole).append("\n");

        if (user.getEducation() != null && !user.getEducation().isBlank()) {
            sb.append("Education: ").append(user.getEducation()).append("\n");
        }

        // Latest Target Job & Required Skills
        if (!jobs.isEmpty()) {
            Job latestJob = jobs.get(0);
            sb.append("Target Company & Job: ").append(latestJob.getJobTitle())
                    .append(" at ").append(latestJob.getCompanyName()).append("\n");
            List<JobRequirement> reqs = jobRequirementRepository.findByJobId(latestJob.getId());
            if (!reqs.isEmpty()) {
                List<String> reqLabels = new ArrayList<>();
                for (JobRequirement jr : reqs) {
                    reqLabels.add(jr.getRequirementText() != null ? jr.getRequirementText()
                            : (jr.getSkill() != null ? jr.getSkill().getName() : ""));
                }
                sb.append("Required Job Skills & Qualifications: ").append(String.join(", ", reqLabels)).append("\n");
            }
        }

        // Latest Resume Analysis (Matched vs Missing skills)
        List<ResumeAnalysis> analyses = resumeAnalysisRepository.findByResumeUserIdOrderByCreatedAtDesc(user.getId());
        if (!analyses.isEmpty()) {
            ResumeAnalysis latestAnalysis = analyses.get(0);
            if (latestAnalysis.getMatchingSkills() != null && !latestAnalysis.getMatchingSkills().isBlank()) {
                sb.append("Verified Resume Strengths: ").append(latestAnalysis.getMatchingSkills()).append("\n");
            }
            if (latestAnalysis.getMissingSkills() != null && !latestAnalysis.getMissingSkills().isBlank()) {
                sb.append("Missing Skills / Areas to Learn: ").append(latestAnalysis.getMissingSkills()).append("\n");
            }
        }

        // Active / Latest Resume Excerpt
        Optional<Resume> activeResume = resumeRepository.findFirstByUserIdAndIsActiveTrue(user.getId());
        Resume resume = activeResume.orElseGet(() -> {
            List<Resume> all = resumeRepository.findByUserIdOrderByVersionNumberDesc(user.getId());
            return all.isEmpty() ? null : all.get(0);
        });
        if (resume != null && resume.getRawText() != null && !resume.getRawText().isBlank()) {
            String snippet = resume.getRawText().length() > 2000
                    ? resume.getRawText().substring(0, 2000) + "..."
                    : resume.getRawText();
            sb.append("\nCandidate's Resume Context:\n").append(snippet).append("\n");
        }

        return new CandidateContext(truncate(effectiveRole, 145), sb.toString());
    }

    private String buildRecentThreadContext(Long sessionId, Long excludeMessageId) {
        List<DoubtMessage> msgs = messageRepository.findBySessionIdOrderByCreatedAtAscIdAsc(sessionId);
        if (msgs.isEmpty()) return "";
        int start = Math.max(0, msgs.size() - 9);
        StringBuilder sb = new StringBuilder();
        for (int i = start; i < msgs.size(); i++) {
            DoubtMessage m = msgs.get(i);
            if (m.getId().equals(excludeMessageId)) continue;
            sb.append(m.getSenderRole() == DoubtMessage.SenderRole.USER ? "Candidate: " : "Assistant: ")
                    .append(m.getContent()).append("\n\n");
        }
        return sb.toString().trim();
    }

    private String normalizeCleanSpacing(String raw) {
        return raw.replace("\r\n", "\n")
                .replaceAll("(?m)^#{1,6}\\s*", "")
                .replace("**", "")
                .replaceAll("\n{3,}", "\n\n")
                .trim();
    }

    private String buildFallbackAnswer(String role, String question) {
        return "Core Concept\n" +
                "Let's break down your question in the context of " + role + ".\n\n" +
                "How to Approach This\n" +
                "1. Identify the underlying principles or rules behind: \"" + question + "\".\n" +
                "2. Connect those concepts directly to practical scenarios encountered by a " + role + ".\n\n" +
                "Note\n" +
                "• The AI service is temporarily unreachable—please resend your question shortly for a full walkthrough.";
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

    private record CandidateContext(String targetRole, String promptSummary) {}
}
