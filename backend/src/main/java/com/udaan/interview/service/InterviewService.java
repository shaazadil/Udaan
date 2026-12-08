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

        String sysPrompt = "You are an expert Senior Interviewer evaluating a candidate for the role/profession '" + roleTitle + "'. " +
                "Generate 3 precise, realistic mock interview questions strictly tailored to '" + roleTitle + "' for the '" + categoryName + "' category at '" + difficultyName + "' level. " +
                "Adapt to ANY domain (healthcare, finance, law, design, marketing, operations, engineering, etc.) without assuming software engineering unless the role requires it. " +
                "Output ONLY a JSON array of 3 objects with keys: questionText, questionType, expectedRubric, skillName.";
        String userPrompt = "Role / Profession: " + roleTitle + ", Category: " + categoryName + ", Difficulty: " + difficultyName;

        String aiResp = groqClient.generateChatCompletion(sysPrompt, userPrompt, "INTERVIEW", "QUESTION_GENERATION", user);
        String cleanJson = groqClient.extractJsonBlock(aiResp);

        boolean parsedAiQuestions = false;
        if (cleanJson != null && cleanJson.startsWith("[")) {
            try {
                JsonNode arrayNode = objectMapper.readTree(cleanJson);
                int order = 1;
                for (JsonNode item : arrayNode) {
                    String qText = item.path("questionText").asText();
                    String qType = item.path("questionType").asText(categoryName);
                    String rubric = item.path("expectedRubric").asText("Clear domain reasoning, structured justification, and real-world trade-offs.");
                    String skillName = item.path("skillName").asText(roleTitle);

                    Skill skill = skillRepository.findByNameIgnoreCase(skillName).orElse(null);
                    InterviewQuestion iq = new InterviewQuestion(session, skill, qText, qType, rubric, order++);
                    questionRepository.save(iq);
                }
                parsedAiQuestions = true;
            } catch (Exception ignored) {}
        }

        if (!parsedAiQuestions) {
            List<String[]> defaults = List.of(
                    new String[]{"Walk through a complex real-world problem or case you solved in the context of " + roleTitle + ". What methodology did you apply and how did you measure success?", categoryName, "Must explain context, reasoning, domain tools/standards applied, and measurable outcome.", roleTitle},
                    new String[]{"What are the biggest operational risks or trade-offs a " + roleTitle + " faces in high-pressure scenarios, and how do you mitigate them?", "CONCEPTUAL", "Must identify realistic domain risks, decision criteria, and practical safeguards.", roleTitle},
                    new String[]{"Tell me about a time you had to communicate a difficult finding or recommendation to stakeholders with differing priorities.", "BEHAVIORAL", "Must articulate STAR method: Situation, Task, Action, and measurable Result.", "Communication"}
            );

            int order = 1;
            for (String[] def : defaults) {
                Skill skill = skillRepository.findByNameIgnoreCase(def[3]).orElse(null);
                InterviewQuestion iq = new InterviewQuestion(session, skill, def[0], def[1], def[2], order++);
                questionRepository.save(iq);
            }
        }

        return mapToSessionResponse(session);
    }

    @Transactional
    public EvaluationDto submitAnswer(Long sessionId, SubmitAnswerRequest req) {
        InterviewQuestion question = questionRepository.findById(req.getQuestionId())
                .orElseThrow(() -> new IllegalArgumentException("Question not found: " + req.getQuestionId()));

        Optional<InterviewAnswer> existingAnswer = answerRepository.findByQuestionId(req.getQuestionId());
        InterviewAnswer answer = existingAnswer.orElseGet(() -> new InterviewAnswer(question, req.getUserAnswer()));
        answer.setUserAnswer(req.getUserAnswer());
        answer.setSubmittedAt(LocalDateTime.now());
        answerRepository.save(answer);

        // Grade response via Groq across any profession
        String sysPrompt = "You are a strict Domain Interviewer evaluating a candidate's answer. Return strictly a JSON object with keys: score (0-100 integer), strengths, weaknesses, improvementTips, idealAnswer, conceptsToRevise, followUpQuestion.";
        String userPrompt = "Question: " + question.getQuestionText() + "\n" +
                "Expected Rubric: " + question.getExpectedRubric() + "\n" +
                "Candidate Answer: " + req.getUserAnswer();

        String aiResp = groqClient.generateChatCompletion(sysPrompt, userPrompt, "INTERVIEW", "ANSWER_EVALUATION", question.getSession().getUser());
        String cleanJson = groqClient.extractJsonBlock(aiResp);

        int score = 75;
        String strengths = "Clear structure and logical framing of key concepts.";
        String weaknesses = "Could provide deeper practical details, edge cases, and measurable examples.";
        String tips = "Ground your explanation with concrete real-world examples and clear trade-offs.";
        String ideal = "An ideal response directly addresses every criterion in the evaluation rubric with concrete evidence.";
        String revise = question.getSkill() != null ? question.getSkill().getName() : "Core Domain Concepts";
        String followUp = "How would you adapt this approach under stricter real-world constraints or higher volume?";

        if (cleanJson != null && cleanJson.startsWith("{")) {
            try {
                JsonNode root = objectMapper.readTree(cleanJson);
                score = root.path("score").asInt(80);
                strengths = root.path("strengths").asText(strengths);
                weaknesses = root.path("weaknesses").asText(weaknesses);
                tips = root.path("improvementTips").asText(tips);
                ideal = root.path("idealAnswer").asText(ideal);
                revise = root.path("conceptsToRevise").asText(revise);
                followUp = root.path("followUpQuestion").asText(followUp);
            } catch (Exception ignored) {}
        } else {
            // Deterministic score based on response depth
            int wordCount = req.getUserAnswer().trim().split("\\s+").length;
            score = Math.min(95, Math.max(50, 60 + (wordCount / 5)));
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
