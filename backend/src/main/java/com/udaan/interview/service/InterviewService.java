package com.udaan.interview.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.udaan.ai.client.GroqClient;
import com.udaan.career.entity.Job;
import com.udaan.career.repository.JobRepository;
import com.udaan.interview.dto.InterviewDtos.*;
import com.udaan.interview.entity.*;
import com.udaan.interview.repository.*;
import com.udaan.profile.entity.User;
import com.udaan.profile.repository.UserRepository;
import com.udaan.skills.entity.Skill;
import com.udaan.skills.repository.SkillRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.*;

@Service
public class InterviewService {

    private final InterviewSessionRepository sessionRepository;
    private final InterviewQuestionRepository questionRepository;
    private final InterviewAnswerRepository answerRepository;
    private final AnswerEvaluationRepository evaluationRepository;
    private final UserRepository userRepository;
    private final JobRepository jobRepository;
    private final SkillRepository skillRepository;
    private final GroqClient groqClient;
    private final ObjectMapper objectMapper;

    public InterviewService(InterviewSessionRepository sessionRepository,
                            InterviewQuestionRepository questionRepository,
                            InterviewAnswerRepository answerRepository,
                            AnswerEvaluationRepository evaluationRepository,
                            UserRepository userRepository,
                            JobRepository jobRepository,
                            SkillRepository skillRepository,
                            GroqClient groqClient,
                            ObjectMapper objectMapper) {
        this.sessionRepository = sessionRepository;
        this.questionRepository = questionRepository;
        this.answerRepository = answerRepository;
        this.evaluationRepository = evaluationRepository;
        this.userRepository = userRepository;
        this.jobRepository = jobRepository;
        this.skillRepository = skillRepository;
        this.groqClient = groqClient;
        this.objectMapper = objectMapper;
    }

    public List<SessionResponse> getUserSessions(Long userId) {
        List<InterviewSession> sessions = sessionRepository.findByUserIdOrderByCreatedAtDesc(userId);
        List<SessionResponse> result = new ArrayList<>();
        for (InterviewSession s : sessions) {
            result.add(mapToSessionResponse(s));
        }
        return result;
    }

    public SessionResponse getSessionById(Long sessionId) {
        InterviewSession s = sessionRepository.findById(sessionId)
                .orElseThrow(() -> new IllegalArgumentException("Session not found: " + sessionId));
        return mapToSessionResponse(s);
    }

    @Transactional
    public SessionResponse startInterviewSession(Long userId, CreateSessionRequest req) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("User not found: " + userId));

        Job job = null;
        if (req.getJobId() != null) {
            job = jobRepository.findById(req.getJobId()).orElse(null);
        }

        InterviewSession session = new InterviewSession();
        session.setUser(user);
        session.setJob(job);
        session.setCategory(InterviewSession.InterviewCategory.valueOf(req.getCategory()));
        session.setDifficulty(InterviewSession.InterviewDifficulty.valueOf(req.getDifficulty()));
        session.setStatus(InterviewSession.SessionStatus.IN_PROGRESS);
        sessionRepository.save(session);

        String roleTitle = (req.getTargetRole() != null && !req.getTargetRole().trim().isEmpty())
                ? req.getTargetRole().trim()
                : (job != null ? job.getJobTitle() : (user.getTargetRole() != null && !user.getTargetRole().isBlank() ? user.getTargetRole() : "Target Profession"));

        String categoryName = req.getCategory() != null ? req.getCategory() : "TECHNICAL";
        String difficultyName = req.getDifficulty() != null ? req.getDifficulty() : "INTERMEDIATE";
        String focusTopic = (req.getTopic() != null && !req.getTopic().trim().isEmpty())
                ? req.getTopic().trim() : null;
        int questionCount = req.getQuestionCount() != null
                ? Math.max(1, Math.min(30, req.getQuestionCount()))
                : 3;

        int savedCount = 0;
        List<String> generatedSummaries = new ArrayList<>();
        int batchLimit = 10;

        while (savedCount < questionCount) {
            int remaining = questionCount - savedCount;
            int batchSize = Math.min(batchLimit, remaining);

            String topicInstruction = focusTopic != null
                    ? "ALL " + batchSize + " questions MUST focus strictly on the specific topic/subject: '" + focusTopic + "' within the context of '" + roleTitle + "'. "
                    : "Cover a well-balanced mix of core competencies expected for '" + roleTitle + "'. ";
            String avoidDuplicates = generatedSummaries.isEmpty()
                    ? ""
                    : "\nAvoid repeating or overlapping with these already-generated questions:\n- " + String.join("\n- ", generatedSummaries);

            String sysPrompt = "You are an expert Senior Interviewer evaluating a candidate for the role/profession '" + roleTitle + "'. " +
                    "Generate EXACTLY " + batchSize + " distinct, realistic mock interview questions tailored strictly to '" + roleTitle + "' for the '" + categoryName + "' category at '" + difficultyName + "' difficulty. " +
                    topicInstruction +
                    "Adapt to ANY domain (healthcare, finance, law, design, marketing, operations, engineering, etc.) without assuming software engineering unless the role or topic requires it. " +
                    "Keep questionText crisp and realistic. Output ONLY a JSON array of EXACTLY " + batchSize + " objects with keys: questionText, questionType, expectedRubric, skillName.";
            String userPrompt = "Role / Profession: " + roleTitle +
                    "\nSpecific Interview Topic: " + (focusTopic != null ? focusTopic : "General Role Assessment") +
                    "\nCategory: " + categoryName +
                    "\nDifficulty: " + difficultyName +
                    "\nBatch Question Count: " + batchSize + avoidDuplicates;

            String aiResp = groqClient.generateChatCompletion(sysPrompt, userPrompt, "INTERVIEW", "QUESTION_GENERATION", user);
            String cleanJson = groqClient.extractJsonBlock(aiResp);

            int addedInBatch = 0;
            if (cleanJson != null && cleanJson.startsWith("[")) {
                try {
                    JsonNode arrayNode = objectMapper.readTree(cleanJson);
                    for (JsonNode item : arrayNode) {
                        if (savedCount >= questionCount) break;
                        String qText = item.path("questionText").asText("").trim();
                        if (qText.isBlank()) continue;
                        String qType = item.path("questionType").asText(categoryName);
                        if (qType.length() > 75) qType = qType.substring(0, 75);
                        String rubric = item.path("expectedRubric").asText("Clear domain reasoning, structured justification, and real-world trade-offs.");
                        String skillName = item.path("skillName").asText(focusTopic != null ? focusTopic : roleTitle);
                        if (skillName.length() > 95) skillName = skillName.substring(0, 95);

                        Skill skill = skillRepository.findByNameIgnoreCase(skillName).orElse(null);
                        InterviewQuestion iq = new InterviewQuestion(session, skill, qText, qType, rubric, ++savedCount);
                        questionRepository.save(iq);
                        generatedSummaries.add(qText.length() > 90 ? qText.substring(0, 90) : qText);
                        addedInBatch++;
                    }
                } catch (Exception ignored) {}
            }
            if (addedInBatch == 0) {
                break; // Avoid infinite retry loop if Groq is offline
            }
        }

        // Top up to exact requested questionCount if AI returned fewer or was unreachable
        if (savedCount < questionCount) {
            String subject = focusTopic != null ? focusTopic : roleTitle;
            List<String[]> fallbackTemplates = List.of(
                    new String[]{"Walk through a challenging real-world scenario involving " + subject + " as a " + roleTitle + ". What methodology did you apply and how did you measure success?", categoryName, "Must explain context, reasoning, domain tools/standards applied, and measurable outcome.", subject},
                    new String[]{"What are the critical edge cases, risks, or trade-offs related to " + subject + " at a " + difficultyName.toLowerCase() + " level, and how do you mitigate them?", "CONCEPTUAL", "Must identify realistic domain risks, decision criteria, and practical safeguards.", subject},
                    new String[]{"Tell me about a time you had to explain a complex decision or finding around " + subject + " to stakeholders with competing priorities.", "BEHAVIORAL", "Must articulate STAR method: Situation, Task, Action, and measurable Result.", "Communication"}
            );

            int idx = 0;
            while (savedCount < questionCount) {
                String[] tpl = fallbackTemplates.get(idx % fallbackTemplates.size());
                String qText = idx < fallbackTemplates.size()
                        ? tpl[0]
                        : "Scenario #" + (savedCount + 1) + " on " + subject + ": Describe how you would diagnose, evaluate trade-offs, and validate a decision for a " + roleTitle + " team at " + difficultyName.toLowerCase() + " difficulty.";
                Skill skill = skillRepository.findByNameIgnoreCase(tpl[3]).orElse(null);
                InterviewQuestion iq = new InterviewQuestion(session, skill, qText, tpl[1], tpl[2], ++savedCount);
                questionRepository.save(iq);
                idx++;
            }
        }

        return mapToSessionResponse(session);
    }

    @Transactional
    public EvaluationDto submitAnswer(Long sessionId, SubmitAnswerRequest req) {
        InterviewQuestion question = questionRepository.findById(req.getQuestionId())
                .orElseThrow(() -> new IllegalArgumentException("Question not found: " + req.getQuestionId()));
        return evaluateTranscriptAndSave(question, req.getUserAnswer(), false);
    }

    @Transactional
    public ChatTurnResponse processChatTurn(Long sessionId, ChatTurnRequest req) {
        InterviewQuestion question = questionRepository.findById(req.getQuestionId())
                .orElseThrow(() -> new IllegalArgumentException("Question not found: " + req.getQuestionId()));

        if (!question.getSession().getId().equals(sessionId)) {
            throw new IllegalArgumentException("Question does not belong to session: " + sessionId);
        }

        String currentMessage = req.getUserMessage() != null ? req.getUserMessage().trim() : "";
        List<ChatHistoryItem> history = req.getHistory() != null ? req.getHistory() : Collections.emptyList();

        int priorCandidateTurns = 0;
        StringBuilder transcriptBuilder = new StringBuilder();
        for (ChatHistoryItem item : history) {
            if (item.getContent() != null && !item.getContent().isBlank()) {
                String roleLabel = "interviewer".equalsIgnoreCase(item.getRole()) ? "Interviewer" : "Candidate";
                transcriptBuilder.append(roleLabel).append(": ").append(item.getContent().trim()).append("\n");
                if ("candidate".equalsIgnoreCase(item.getRole())) {
                    priorCandidateTurns++;
                }
            }
        }
        if (!currentMessage.isBlank()) {
            transcriptBuilder.append("Candidate: ").append(currentMessage).append("\n");
        }

        String fullTranscript = transcriptBuilder.toString().trim();
        if (fullTranscript.isEmpty()) {
            throw new IllegalArgumentException("Please enter your response before sending.");
        }

        boolean shouldConclude = Boolean.TRUE.equals(req.getConcludeQuestion()) || priorCandidateTurns >= 1;

        ChatTurnResponse response = new ChatTurnResponse();
        response.setQuestionId(question.getId());

        if (!shouldConclude) {
            // Ask an adaptive decisional-thinking follow-up question based strictly on what the user wrote
            String sysPrompt = "You are an adaptive, Socratic Executive Interviewer conducting a conversational mock interview. " +
                    "Your goal is to strengthen the candidate's DECISIONAL THINKING (evaluating trade-offs, edge cases, risk consequences, resource constraints, and prioritization).\n" +
                    "Analyze the candidate's response to the interview question below. Briefly acknowledge 1 specific thing they addressed (in 1 crisp sentence), then ask ONE sharp, realistic follow-up question tailored directly to their answer that probes a missing edge case, alternative choice, or real-world consequence. Do NOT reveal the ideal answer yet.\n" +
                    "Output ONLY valid JSON: { \"interviewerMessage\": \"...\", \"decisionalFocus\": \"2-4 word focus tag e.g. Risk Trade-off / Constraint Analysis / Edge Case Judgment\" }";

            String userPrompt = "Question: " + question.getQuestionText() + "\n" +
                    "Rubric Focus: " + question.getExpectedRubric() + "\n" +
                    "Candidate's Response:\n" + currentMessage;

            String aiResp = groqClient.generateChatCompletion(sysPrompt, userPrompt, "INTERVIEW", "CHAT_FOLLOWUP", question.getSession().getUser());
            String cleanJson = groqClient.extractJsonBlock(aiResp);

            String followUpMsg = "Interesting approach. What trade-offs or risks would change your decision if key constraints tightened unexpectedly, and what would you prioritize first?";
            String focusTag = "Trade-off & Risk Analysis";

            if (cleanJson != null && cleanJson.startsWith("{")) {
                try {
                    JsonNode root = objectMapper.readTree(cleanJson);
                    String msg = root.path("interviewerMessage").asText("").trim();
                    String tag = root.path("decisionalFocus").asText("").trim();
                    if (!msg.isBlank()) followUpMsg = msg;
                    if (!tag.isBlank()) focusTag = tag;
                } catch (Exception ignored) {}
            }

            response.setInterviewerMessage(followUpMsg);
            response.setDecisionalFocus(focusTag);
            response.setQuestionCompleted(false);
            return response;
        }

        // Evaluate the complete multi-turn response & save to MySQL
        EvaluationDto evaluation = evaluateTranscriptAndSave(question, fullTranscript, true);
        response.setQuestionCompleted(true);
        response.setEvaluation(evaluation);
        response.setDecisionalFocus("Final Decisional Evaluation");
        response.setInterviewerMessage("Thanks for walking through your reasoning and follow-up decisions. I've graded your full response (" +
                evaluation.getScore() + "/100) with strengths, decision-making feedback, and a benchmark response below.");
        return response;
    }

    private EvaluationDto evaluateTranscriptAndSave(InterviewQuestion question, String candidateResponse, boolean isConversational) {
        Optional<InterviewAnswer> existingAnswer = answerRepository.findByQuestionId(question.getId());
        InterviewAnswer answer = existingAnswer.orElseGet(() -> new InterviewAnswer(question, candidateResponse));
        answer.setUserAnswer(candidateResponse);
        answer.setSubmittedAt(LocalDateTime.now());
        answerRepository.save(answer);

        String extraInstruction = isConversational
                ? "The candidate engaged in a multi-turn interview dialogue with follow-up probing. Weight their decisional thinking, adaptability to constraints, and trade-off justification strongly."
                : "Evaluate domain accuracy, depth, and decisional clarity.";

        String sysPrompt = "You are a strict Domain Interviewer evaluating a candidate's answer. " + extraInstruction +
                " Return strictly a JSON object with keys: score (0-100 integer), strengths, weaknesses, improvementTips, idealAnswer, conceptsToRevise, followUpQuestion.";
        String userPrompt = "Question: " + question.getQuestionText() + "\n" +
                "Expected Rubric: " + question.getExpectedRubric() + "\n" +
                "Candidate Response:\n" + candidateResponse;

        String aiResp = groqClient.generateChatCompletion(sysPrompt, userPrompt, "INTERVIEW",
                isConversational ? "CHAT_EVALUATION" : "ANSWER_EVALUATION", question.getSession().getUser());
        String cleanJson = groqClient.extractJsonBlock(aiResp);

        int score = 75;
        String strengths = "Clear structure and logical framing of key concepts.";
        String weaknesses = "Could strengthen decisional justification across edge cases and real-world trade-offs.";
        String tips = "Explicitly compare alternative options and state why your chosen decision handles constraints best.";
        String ideal = "An ideal response directly addresses every criterion in the evaluation rubric with concrete evidence and trade-off reasoning.";
        String revise = question.getSkill() != null ? question.getSkill().getName() : "Core Domain Concepts";
        String followUp = "How would you adapt this decision under stricter real-world constraints or higher volume?";

        if (cleanJson != null && cleanJson.startsWith("{")) {
            try {
                JsonNode root = objectMapper.readTree(cleanJson);
                score = root.path("score").asInt(80);
                strengths = extractTextOrArray(root, "strengths", strengths);
                weaknesses = extractTextOrArray(root, "weaknesses", weaknesses);
                tips = extractTextOrArray(root, "improvementTips", tips);
                ideal = extractTextOrArray(root, "idealAnswer", ideal);
                revise = extractTextOrArray(root, "conceptsToRevise", revise);
                followUp = extractTextOrArray(root, "followUpQuestion", followUp);
            } catch (Exception ignored) {}
        } else {
            int wordCount = candidateResponse.trim().split("\\s+").length;
            score = Math.min(95, Math.max(45, 55 + (wordCount / 5)));
        }

        AnswerEvaluation eval = evaluationRepository.findByAnswerId(answer.getId())
                .orElseGet(AnswerEvaluation::new);
        eval.setAnswer(answer);
        eval.setScore(score);
        eval.setStrengths(strengths);
        eval.setWeaknesses(weaknesses);
        eval.setImprovementTips(tips);
        eval.setIdealAnswer(ideal);
        eval.setConceptsToRevise(revise);
        evaluationRepository.save(eval);

        EvaluationDto dto = new EvaluationDto();
        dto.setAnswerId(answer.getId());
        dto.setScore(score);
        dto.setStrengths(strengths);
        dto.setWeaknesses(weaknesses);
        dto.setImprovementTips(tips);
        dto.setIdealAnswer(ideal);
        dto.setConceptsToRevise(revise);
        dto.setFollowUpQuestion(followUp);
        return dto;
    }

    private String extractTextOrArray(JsonNode root, String field, String defaultVal) {
        JsonNode node = root.path(field);
        if (node.isMissingNode() || node.isNull()) return defaultVal;
        if (node.isArray()) {
            List<String> parts = new ArrayList<>();
            for (JsonNode item : node) {
                String txt = item.asText("").trim();
                if (!txt.isBlank()) parts.add("• " + txt);
            }
            return parts.isEmpty() ? defaultVal : String.join("\n", parts);
        }
        String text = node.asText("").trim();
        return text.isBlank() ? defaultVal : text;
    }

    @Transactional
    public SessionResponse completeSession(Long sessionId) {
        InterviewSession session = sessionRepository.findById(sessionId)
                .orElseThrow(() -> new IllegalArgumentException("Session not found: " + sessionId));

        List<InterviewQuestion> questions = questionRepository.findBySessionIdOrderBySequenceOrderAsc(sessionId);
        double totalScore = 0.0;
        int evaluatedCount = 0;

        for (InterviewQuestion q : questions) {
            Optional<InterviewAnswer> ans = answerRepository.findByQuestionId(q.getId());
            if (ans.isPresent()) {
                Optional<AnswerEvaluation> eval = evaluationRepository.findByAnswerId(ans.get().getId());
                if (eval.isPresent()) {
                    totalScore += eval.get().getScore();
                    evaluatedCount++;
                }
            }
        }

        double avg = evaluatedCount > 0 ? (totalScore / evaluatedCount) : 0.0;
        session.setOverallScore(BigDecimal.valueOf(avg).setScale(2, RoundingMode.HALF_UP));
        session.setStatus(InterviewSession.SessionStatus.COMPLETED);
        session.setCompletedAt(LocalDateTime.now());
        String revisionSkill = (questions.isEmpty() || questions.get(0).getSkill() == null)
                ? (session.getJob() != null ? session.getJob().getJobTitle() : "core full-stack architecture principles")
                : questions.get(0).getSkill().getName() + " and associated design trade-offs";
        session.setSummaryFeedback("Session completed across " + questions.size() + " questions with an average score of " +
                session.getOverallScore() + "/100. Key areas highlighted for revision: review " + revisionSkill + ".");
        sessionRepository.save(session);

        return mapToSessionResponse(session);
    }

    private SessionResponse mapToSessionResponse(InterviewSession session) {
        SessionResponse res = new SessionResponse();
        res.setId(session.getId());
        res.setJobId(session.getJob() != null ? session.getJob().getId() : null);
        res.setJobTitle(session.getJob() != null ? session.getJob().getJobTitle() : "General Target Role");
        res.setCategory(session.getCategory().name());
        res.setDifficulty(session.getDifficulty().name());
        res.setStatus(session.getStatus().name());
        res.setOverallScore(session.getOverallScore());
        res.setSummaryFeedback(session.getSummaryFeedback());
        res.setCreatedAt(session.getCreatedAt().toString());

        List<InterviewQuestion> questions = questionRepository.findBySessionIdOrderBySequenceOrderAsc(session.getId());
        List<QuestionDto> qDtos = new ArrayList<>();
        for (InterviewQuestion q : questions) {
            QuestionDto qd = new QuestionDto();
            qd.setId(q.getId());
            qd.setQuestionText(q.getQuestionText());
            qd.setQuestionType(q.getQuestionType());
            qd.setExpectedRubric(q.getExpectedRubric());
            qd.setSequenceOrder(q.getSequenceOrder());
            qd.setSkillName(q.getSkill() != null ? q.getSkill().getName() : "General");

            Optional<InterviewAnswer> ans = answerRepository.findByQuestionId(q.getId());
            if (ans.isPresent()) {
                qd.setUserAnswer(ans.get().getUserAnswer());
                Optional<AnswerEvaluation> eval = evaluationRepository.findByAnswerId(ans.get().getId());
                if (eval.isPresent()) {
                    EvaluationDto ed = new EvaluationDto();
                    ed.setAnswerId(ans.get().getId());
                    ed.setScore(eval.get().getScore());
                    ed.setStrengths(eval.get().getStrengths());
                    ed.setWeaknesses(eval.get().getWeaknesses());
                    ed.setImprovementTips(eval.get().getImprovementTips());
                    ed.setIdealAnswer(eval.get().getIdealAnswer());
                    ed.setConceptsToRevise(eval.get().getConceptsToRevise());
                    qd.setEvaluation(ed);
                }
            }
            qDtos.add(qd);
        }
        res.setQuestions(qDtos);
        return res;
    }
}
