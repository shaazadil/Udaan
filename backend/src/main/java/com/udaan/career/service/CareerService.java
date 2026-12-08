package com.udaan.career.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.udaan.ai.client.GroqClient;
import com.udaan.career.dto.CareerDtos.*;
import com.udaan.career.entity.*;
import com.udaan.career.repository.*;
import com.udaan.profile.entity.User;
import com.udaan.profile.repository.UserRepository;
import com.udaan.skills.entity.Skill;
import com.udaan.skills.entity.UserSkill;
import com.udaan.skills.repository.SkillRepository;
import com.udaan.skills.repository.UserSkillRepository;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;

@Service
public class CareerService {

    private final ResumeRepository resumeRepository;
    private final JobRepository jobRepository;
    private final JobRequirementRepository jobRequirementRepository;
    private final ResumeAnalysisRepository resumeAnalysisRepository;
    private final ApplicationRepository applicationRepository;
    private final UserRepository userRepository;
    private final SkillRepository skillRepository;
    private final UserSkillRepository userSkillRepository;
    private final GroqClient groqClient;
    private final ObjectMapper objectMapper;

    public CareerService(ResumeRepository resumeRepository,
                         JobRepository jobRepository,
                         JobRequirementRepository jobRequirementRepository,
                         ResumeAnalysisRepository resumeAnalysisRepository,
                         ApplicationRepository applicationRepository,
                         UserRepository userRepository,
                         SkillRepository skillRepository,
                         UserSkillRepository userSkillRepository,
                         GroqClient groqClient,
                         ObjectMapper objectMapper) {
        this.resumeRepository = resumeRepository;
        this.jobRepository = jobRepository;
        this.jobRequirementRepository = jobRequirementRepository;
        this.resumeAnalysisRepository = resumeAnalysisRepository;
        this.applicationRepository = applicationRepository;
        this.userRepository = userRepository;
        this.skillRepository = skillRepository;
        this.userSkillRepository = userSkillRepository;
        this.groqClient = groqClient;
        this.objectMapper = objectMapper;
    }

    public List<Resume> getUserResumes(Long userId) {
        return resumeRepository.findByUserIdOrderByVersionNumberDesc(userId);
    }

    @Transactional
    public Resume saveResume(Long userId, ResumeRequest request) {
        if (request.getRawText() == null || request.getRawText().trim().isEmpty()) {
            throw new IllegalArgumentException("Resume content cannot be empty.");
        }
        User user = getUserOrThrow(userId);
        String title = (request.getTitle() != null && !request.getTitle().isBlank())
                ? request.getTitle().trim()
                : "Manual Resume";
        Resume resume = createAndActivateResume(user, title, request.getRawText().trim());
        extractAndPersistResumeSkills(user, resume.getRawText());
        return resume;
    }

    @Transactional
    public Resume uploadPdfResume(Long userId, MultipartFile file, String customTitle) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Please attach a valid PDF file.");
        }
        String originalName = file.getOriginalFilename() != null ? file.getOriginalFilename() : "resume.pdf";
        String contentType = file.getContentType() != null ? file.getContentType().toLowerCase() : "";
        if (!originalName.toLowerCase().endsWith(".pdf") && !contentType.contains("pdf")) {
            throw new IllegalArgumentException("Only PDF (.pdf) resume files are supported.");
        }

        String extractedText;
        try (PDDocument document = Loader.loadPDF(file.getBytes())) {
            if (document.isEncrypted()) {
                throw new IllegalArgumentException("This PDF is password-protected. Please upload an unencrypted PDF or use Manual Entry.");
            }
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            extractedText = stripper.getText(document);
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("Failed to read PDF file: " + e.getMessage());
        }

        String normalizedText = extractedText == null ? "" : extractedText.replace("\r\n", "\n").trim();
        if (normalizedText.length() < 40) {
            throw new IllegalArgumentException(
                    "Could not extract readable text from this PDF (it may be a scanned image). Please upload a text-based PDF or enter your resume manually.");
        }

        User user = getUserOrThrow(userId);
        String cleanBaseName = originalName.replaceFirst("(?i)\\.pdf$", "").trim();
        String title = (customTitle != null && !customTitle.isBlank())
                ? customTitle.trim()
                : (cleanBaseName.isBlank() ? "Uploaded PDF Resume" : cleanBaseName + " (PDF)");

        Resume resume = createAndActivateResume(user, title, normalizedText);
        extractAndPersistResumeSkills(user, normalizedText);
        return resume;
    }

    public List<Job> getUserJobs(Long userId) {
        return jobRepository.findByUserIdOrderByCreatedAtDesc(userId);
    }

    public Job getJobById(Long jobId) {
        return jobRepository.findById(jobId)
                .orElseThrow(() -> new IllegalArgumentException("Job not found with id: " + jobId));
    }

    @Transactional
    public Job saveJob(Long userId, JobRequest request) {
        if (request.getJobTitle() == null || request.getJobTitle().isBlank()) {
            throw new IllegalArgumentException("Job title / profession is required.");
        }
        User user = getUserOrThrow(userId);
        String company = (request.getCompanyName() != null && !request.getCompanyName().isBlank())
                ? request.getCompanyName().trim() : "Target Company";
        String desc = request.getDescriptionText() != null ? request.getDescriptionText().trim() : "";

        DiscoveredRequirements discovered = resolveRequirements(user, company, request.getJobTitle().trim(), desc, request.getRequirements());
        String finalDesc = !desc.isBlank() ? desc : discovered.roleSummary;

        Job job = new Job(user, request.getJobTitle().trim(), company, finalDesc);
        job.setLocation(request.getLocation() != null && !request.getLocation().isBlank() ? request.getLocation() : "Not specified");
        job.setEmploymentType(request.getEmploymentType() != null && !request.getEmploymentType().isBlank() ? request.getEmploymentType() : "FULL_TIME");
        jobRepository.save(job);

        persistJobRequirements(job, discovered.items);
        return job;
    }

    @Transactional
    public AnalysisResponse analyzeResumeCompatibility(Long userId, Long resumeId, Long jobId) {
        AnalyzeRequest req = new AnalyzeRequest();
        req.setResumeId(resumeId);
        req.setJobId(jobId);
        return analyzeResumeCompatibility(userId, req);
    }

    @Transactional
    public AnalysisResponse analyzeResumeCompatibility(Long userId, AnalyzeRequest request) {
        User user = getUserOrThrow(userId);
        updateUserProfileFromRequest(user, request);

        Resume resume = resolveResume(user, request);
        JobResolution jobResolution = resolveJobAndRequirements(user, request);
        Job job = jobResolution.job;
        List<JobRequirement> requirements = jobResolution.requirements;

        String strictCandidateCorpus = buildStrictCandidateCorpus(resume, request);
        BaselineEval baseline = computeStrictBaseline(strictCandidateCorpus, requirements);

        AiAlignmentResult aiResult = evaluateStrictAlignmentWithAi(user, resume, job, requirements, strictCandidateCorpus);

        BigDecimal finalScore = aiResult.score != null ? aiResult.score : baseline.score;
        List<String> matching = !aiResult.matching.isEmpty() || aiResult.parsedFromAi ? aiResult.matching : baseline.matching;
        List<String> missing = !aiResult.missing.isEmpty() || aiResult.parsedFromAi ? aiResult.missing : baseline.missing;

        String qualSummary = aiResult.qualificationSummary != null && !aiResult.qualificationSummary.isBlank()
                ? aiResult.qualificationSummary
                : buildFallbackSummary(job, matching, missing);

        String recommendations = aiResult.recommendations != null && !aiResult.recommendations.isBlank()
                ? aiResult.recommendations
                : buildFallbackRecommendations(job, missing);

        String coverLetter = aiResult.coverLetter != null && !aiResult.coverLetter.isBlank()
                ? aiResult.coverLetter
                : buildFallbackCoverLetter(user, job, matching);

        ResumeAnalysis analysis = new ResumeAnalysis();
        analysis.setResume(resume);
        analysis.setJob(job);
        analysis.setCompatibilityScore(finalScore);
        try {
            analysis.setMatchingSkills(objectMapper.writeValueAsString(matching));
            analysis.setMissingSkills(objectMapper.writeValueAsString(missing));
        } catch (Exception ignored) {
            analysis.setMatchingSkills("[]");
            analysis.setMissingSkills("[]");
        }
        analysis.setRecommendations(recommendations);
        analysis.setCoverLetterDraft(coverLetter);
        resumeAnalysisRepository.save(analysis);

        List<String> reqLabels = extractRequirementLabels(requirements);
        return mapToAnalysisResponse(analysis, matching, missing, reqLabels, jobResolution.requirementSource, qualSummary);
    }

    public List<AnalysisResponse> getAnalysisHistory(Long userId) {
        List<ResumeAnalysis> analyses = resumeAnalysisRepository.findByResumeUserIdOrderByCreatedAtDesc(userId);
        List<AnalysisResponse> responses = new ArrayList<>();
        for (ResumeAnalysis ra : analyses) {
            List<String> matching = parseJsonList(ra.getMatchingSkills());
            List<String> missing = parseJsonList(ra.getMissingSkills());
            List<JobRequirement> reqs = jobRequirementRepository.findByJobId(ra.getJob().getId());
            responses.add(mapToAnalysisResponse(ra, matching, missing, extractRequirementLabels(reqs), "SAVED_JOB", null));
        }
        return responses;
    }

    public List<Application> getUserApplications(Long userId) {
        return applicationRepository.findByUserIdOrderByUpdatedAtDesc(userId);
    }

    @Transactional
    public Application trackApplication(Long userId, ApplicationRequest request) {
        User user = getUserOrThrow(userId);
        Job job = jobRepository.findById(request.getJobId())
                .orElseThrow(() -> new IllegalArgumentException("Job not found: " + request.getJobId()));

        Application app = new Application(user, job, Application.ApplicationStatus.valueOf(request.getStatus()));
        app.setAppliedDate(request.getAppliedDate() != null && !request.getAppliedDate().isBlank()
                ? LocalDate.parse(request.getAppliedDate())
                : LocalDate.now());
        app.setNotes(request.getNotes());
        app.setSalaryOffered(request.getSalaryOffered());
        return applicationRepository.save(app);
    }

    @Transactional
    public Application updateApplicationStatus(Long applicationId, String status, String notes) {
        Application app = applicationRepository.findById(applicationId)
                .orElseThrow(() -> new IllegalArgumentException("Application not found: " + applicationId));
        app.setStatus(Application.ApplicationStatus.valueOf(status));
        if (notes != null) app.setNotes(notes);
        return applicationRepository.save(app);
    }

    private User getUserOrThrow(Long userId) {
        return userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("User not found with id: " + userId));
    }

    private Resume createAndActivateResume(User user, String title, String rawText) {
        List<Resume> existing = resumeRepository.findByUserIdOrderByVersionNumberDesc(user.getId());
        int nextVersion = 1;
        for (Resume old : existing) {
            if (old.getVersionNumber() != null && old.getVersionNumber() >= nextVersion) {
                nextVersion = old.getVersionNumber() + 1;
            }
            if (Boolean.TRUE.equals(old.getIsActive())) {
                old.setIsActive(false);
                resumeRepository.save(old);
            }
        }
        Resume resume = new Resume(user, title, rawText, nextVersion);
        resume.setIsActive(true);
        return resumeRepository.save(resume);
    }

    private void updateUserProfileFromRequest(User user, AnalyzeRequest request) {
        boolean userUpdated = false;
        if (request.getCandidateName() != null && !request.getCandidateName().trim().isEmpty()
                && !request.getCandidateName().trim().equalsIgnoreCase(user.getName())) {
            user.setName(request.getCandidateName().trim());
            userUpdated = true;
        }
        if (request.getEducation() != null && !request.getEducation().trim().isEmpty()) {
            user.setEducation(request.getEducation().trim());
            userUpdated = true;
        }
        if (request.getExperienceLevel() != null && !request.getExperienceLevel().trim().isEmpty()) {
            user.setExperienceSummary(request.getExperienceLevel().trim());
            userUpdated = true;
        }
        if (request.getCustomJobTitle() != null && !request.getCustomJobTitle().trim().isEmpty()
                && (user.getTargetRole() == null || !user.getTargetRole().equalsIgnoreCase(request.getCustomJobTitle().trim()))) {
            user.setTargetRole(request.getCustomJobTitle().trim());
            userUpdated = true;
        }
        if (userUpdated) {
            userRepository.save(user);
        }
    }

    private Resume resolveResume(User user, AnalyzeRequest request) {
        if (request.getCustomResumeText() != null && !request.getCustomResumeText().trim().isEmpty()) {
            String title = (request.getCustomResumeTitle() != null && !request.getCustomResumeTitle().isBlank())
                    ? request.getCustomResumeTitle().trim()
                    : (request.getCustomJobTitle() != null && !request.getCustomJobTitle().isBlank()
                        ? "Manual Resume - " + request.getCustomJobTitle().trim()
                        : "Manual Resume");
            Resume resume = createAndActivateResume(user, title, request.getCustomResumeText().trim());
            extractAndPersistResumeSkills(user, resume.getRawText());
            return resume;
        }
        if (request.getResumeId() != null) {
            return resumeRepository.findById(request.getResumeId())
                    .orElseThrow(() -> new IllegalArgumentException("Resume not found with id: " + request.getResumeId()));
        }
        return resumeRepository.findFirstByUserIdAndIsActiveTrue(user.getId())
                .orElseThrow(() -> new IllegalArgumentException("Please upload a PDF resume or enter your resume details first."));
    }

    private JobResolution resolveJobAndRequirements(User user, AnalyzeRequest request) {
        boolean hasCustomJobInput = (request.getCustomJobTitle() != null && !request.getCustomJobTitle().isBlank())
                || (request.getCustomCompanyName() != null && !request.getCustomCompanyName().isBlank())
                || (request.getCustomJobDescription() != null && !request.getCustomJobDescription().isBlank())
                || (request.getCustomRequirements() != null && !request.getCustomRequirements().isEmpty());

        if (hasCustomJobInput) {
            String title = (request.getCustomJobTitle() != null && !request.getCustomJobTitle().isBlank())
                    ? request.getCustomJobTitle().trim()
                    : (user.getTargetRole() != null && !user.getTargetRole().isBlank() ? user.getTargetRole() : "Target Position");
            String company = (request.getCustomCompanyName() != null && !request.getCustomCompanyName().isBlank())
                    ? request.getCustomCompanyName().trim() : "Target Company";
            String desc = request.getCustomJobDescription() != null ? request.getCustomJobDescription().trim() : "";

            DiscoveredRequirements discovered = resolveRequirements(user, company, title, desc, request.getCustomRequirements());
            String storedDesc = !desc.isBlank() ? desc : discovered.roleSummary;

            Job job = new Job(user, title, company, storedDesc);
            jobRepository.save(job);
            List<JobRequirement> savedReqs = persistJobRequirements(job, discovered.items);
            return new JobResolution(job, savedReqs, discovered.source);
        }

        if (request.getJobId() != null) {
            Job job = jobRepository.findById(request.getJobId())
                    .orElseThrow(() -> new IllegalArgumentException("Job not found with id: " + request.getJobId()));
            List<JobRequirement> reqs = jobRequirementRepository.findByJobId(job.getId());
            if (reqs.isEmpty()) {
                DiscoveredRequirements discovered = resolveRequirements(user, job.getCompanyName(), job.getJobTitle(), job.getDescriptionText(), null);
                reqs = persistJobRequirements(job, discovered.items);
                return new JobResolution(job, reqs, discovered.source);
            }
            return new JobResolution(job, reqs, "SAVED_JOB");
        }

        List<Job> jobs = jobRepository.findByUserIdOrderByCreatedAtDesc(user.getId());
        if (!jobs.isEmpty()) {
            Job job = jobs.get(0);
            List<JobRequirement> reqs = jobRequirementRepository.findByJobId(job.getId());
            return new JobResolution(job, reqs, "SAVED_JOB");
        }
        throw new IllegalArgumentException("Please enter a target profession/role and company to analyze against.");
    }

    private DiscoveredRequirements resolveRequirements(User user, String company, String roleTitle, String jobDesc, List<String> userProvidedReqs) {
        if (userProvidedReqs != null && !userProvidedReqs.isEmpty()) {
            List<RequirementSpec> items = new ArrayList<>();
            for (String s : userProvidedReqs) {
                if (s != null && !s.isBlank()) {
                    items.add(new RequirementSpec(s.trim(), true, 4));
                }
            }
            if (!items.isEmpty()) {
                return new DiscoveredRequirements("USER_SPECIFIED",
                        "Target requirements specified for " + roleTitle + " at " + company + ".", items);
            }
        }

        String sysPrompt = "You are a senior global talent intelligence analyst spanning ALL industries (corporate, healthcare, finance, law, design, marketing, education, skilled trades, and engineering). " +
                "Determine the real required skills, tools, academic degrees/licenses, and experience qualifications for the role '" + roleTitle + "' at company '" + company + "'.\n" +
                "Rules:\n" +
                "1. If a Job Description is provided, extract requirements strictly from that posting and set requirementSource to 'JOB_DESCRIPTION'.\n" +
                "2. If no Job Description is provided and you know the real hiring standards for '" + company + "' for this role, set requirementSource to 'COMPANY_SPECIFIC'.\n" +
                "3. If '" + company + "' is small, private, or exact company-specific hiring criteria are unknown, suggest the common real-world skills & qualifications required across peer companies for '" + roleTitle + "' and set requirementSource to 'INDUSTRY_STANDARD_FALLBACK'.\n" +
                "4. NEVER assume software/IT skills unless the role itself requires them.\n" +
                "Return ONLY valid JSON: { \"requirementSource\": \"...\", \"roleSummary\": \"2 sentence summary\", \"requirements\": [ { \"name\": \"concise 2-7 word qualification or skill (max 75 chars)\", \"isMandatory\": true, \"weight\": 5 } ] } (6 to 8 concise items).";

        String userPrompt = "Company: " + company + "\nTarget Role / Profession: " + roleTitle + "\n" +
                (!jobDesc.isBlank() ? "Job Description:\n" + jobDesc : "Job Description: Not provided. Determine company-specific or industry-standard requirements for this role.");

        String aiResp = groqClient.generateChatCompletion(sysPrompt, userPrompt, "CAREER", "JOB_REQUIREMENTS_DISCOVERY", user);
        String cleanJson = groqClient.extractJsonBlock(aiResp);

        if (cleanJson != null && cleanJson.startsWith("{")) {
            try {
                JsonNode root = objectMapper.readTree(cleanJson);
                String source = root.path("requirementSource").asText(!jobDesc.isBlank() ? "JOB_DESCRIPTION" : "INDUSTRY_STANDARD_FALLBACK");
                String summary = root.path("roleSummary").asText("Evaluated qualifications for " + roleTitle + " at " + company + ".");
                List<RequirementSpec> items = new ArrayList<>();
                if (root.has("requirements") && root.get("requirements").isArray()) {
                    for (JsonNode n : root.get("requirements")) {
                        String name = n.path("name").asText("").trim();
                        boolean mandatory = n.path("isMandatory").asBoolean(true);
                        int weight = Math.max(1, Math.min(5, n.path("weight").asInt(4)));
                        if (!name.isBlank()) {
                            items.add(new RequirementSpec(name, mandatory, weight));
                        }
                    }
                }
                if (!items.isEmpty()) {
                    return new DiscoveredRequirements(source, summary, items);
                }
            } catch (Exception ignored) {}
        }

        // Minimal non-tech-biased fallback if Groq is unreachable
        List<RequirementSpec> fallback = new ArrayList<>();
        if (!jobDesc.isBlank()) {
            String[] parts = jobDesc.split("[,;\\n]+");
            for (String p : parts) {
                String trimmed = p.trim();
                if (trimmed.length() >= 3 && trimmed.length() <= 60 && fallback.size() < 8) {
                    fallback.add(new RequirementSpec(trimmed, true, 4));
                }
            }
        }
        if (fallback.isEmpty()) {
            fallback.add(new RequirementSpec(roleTitle + " Domain Expertise", true, 5));
            fallback.add(new RequirementSpec("Relevant Educational Qualification", true, 4));
            fallback.add(new RequirementSpec("Practical / Professional Experience", true, 4));
            fallback.add(new RequirementSpec("Analytical & Communication Skills", false, 3));
        }
        return new DiscoveredRequirements(
                !jobDesc.isBlank() ? "JOB_DESCRIPTION" : "INDUSTRY_STANDARD_FALLBACK",
                "Core qualifications required for " + roleTitle + " at " + company + ".",
                fallback
        );
    }

    private List<JobRequirement> persistJobRequirements(Job job, List<RequirementSpec> specs) {
        List<JobRequirement> saved = new ArrayList<>();
        for (RequirementSpec spec : specs) {
            Skill skill = findOrCreateSkill(spec.name, job.getJobTitle());
            JobRequirement jr = new JobRequirement(job, skill, spec.name, spec.isMandatory, spec.weight);
            saved.add(jobRequirementRepository.save(jr));
        }
        return saved;
    }

    private void extractAndPersistResumeSkills(User user, String resumeText) {
        if (resumeText == null || resumeText.isBlank()) return;

        String sysPrompt = "Extract concrete skills, tools, domain competencies, and certifications explicitly present in the candidate's resume below. " +
                "Works for ANY profession (medical, finance, law, design, marketing, engineering, operations, etc.). " +
                "Do NOT invent or infer unstated skills. Return ONLY a JSON array of concise strings (max 15 items).";
        String userPrompt = "Resume Text:\n" + resumeText.substring(0, Math.min(4000, resumeText.length()));

        String aiResp = groqClient.generateChatCompletion(sysPrompt, userPrompt, "CAREER", "RESUME_SKILL_EXTRACTION", user);
        String cleanJson = groqClient.extractJsonBlock(aiResp);

        List<String> extracted = new ArrayList<>();
        if (cleanJson != null && cleanJson.startsWith("[")) {
            try {
                JsonNode arr = objectMapper.readTree(cleanJson);
                for (JsonNode n : arr) {
                    String s = n.asText("").trim();
                    if (s.length() >= 2 && s.length() <= 80 && !extracted.contains(s)) {
                        extracted.add(s);
                    }
                }
            } catch (Exception ignored) {}
        }

        for (String skillName : extracted) {
            Skill skill = findOrCreateSkill(skillName, "Resume Verified");
            if (userSkillRepository.findByUserIdAndSkillId(user.getId(), skill.getId()).isEmpty()) {
                UserSkill us = new UserSkill(
                        user,
                        skill,
                        UserSkill.ProficiencyLevel.INTERMEDIATE,
                        UserSkill.EvidenceSource.RESUME,
                        "Extracted directly from resume: " + skillName
                );
                userSkillRepository.save(us);
            }
        }
    }

    private String buildStrictCandidateCorpus(Resume resume, AnalyzeRequest request) {
        StringBuilder sb = new StringBuilder();
        sb.append(resume.getRawText());
        if (request.getEducation() != null && !request.getEducation().isBlank()) {
            sb.append("\nEducation: ").append(request.getEducation().trim());
        }
        if (request.getExperienceLevel() != null && !request.getExperienceLevel().isBlank()) {
            sb.append("\nExperience Summary: ").append(request.getExperienceLevel().trim());
        }
        if (request.getUserDeclaredSkills() != null && !request.getUserDeclaredSkills().isBlank()) {
            sb.append("\nAdditional Declared Skills: ").append(request.getUserDeclaredSkills().trim());
        }
        return sb.toString();
    }

    private BaselineEval computeStrictBaseline(String strictCandidateCorpus, List<JobRequirement> requirements) {
        String lower = strictCandidateCorpus.toLowerCase();
        List<String> matching = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        double matchedWeight = 0.0;
        double totalWeight = 0.0;

        for (JobRequirement req : requirements) {
            int weight = req.getWeight() != null ? req.getWeight() : 3;
            totalWeight += weight;
            String label = req.getSkill() != null ? req.getSkill().getName() : req.getRequirementText();
            if (label != null && lower.contains(label.toLowerCase())) {
                matchedWeight += weight;
                if (!matching.contains(label)) matching.add(label);
            } else if (label != null && !missing.contains(label)) {
                missing.add(label);
            }
        }

        double rawScore = totalWeight > 0 ? (matchedWeight / totalWeight) * 100.0 : 0.0;
        BigDecimal score = BigDecimal.valueOf(Math.min(100.0, Math.max(0.0, rawScore)))
                .setScale(2, RoundingMode.HALF_UP);
        return new BaselineEval(score, matching, missing);
    }

    private AiAlignmentResult evaluateStrictAlignmentWithAi(User user,
                                                            Resume resume,
                                                            Job job,
                                                            List<JobRequirement> requirements,
                                                            String strictCandidateCorpus) {
        StringBuilder reqText = new StringBuilder();
        for (JobRequirement jr : requirements) {
            reqText.append("- ")
                    .append(jr.getRequirementText())
                    .append(Boolean.TRUE.equals(jr.getIsMandatory()) ? " [MANDATORY, weight=" : " [PREFERRED, weight=")
                    .append(jr.getWeight() != null ? jr.getWeight() : 3)
                    .append("/5]\n");
        }

        String sysPrompt = "You are a STRICT, impartial Executive Recruiter and Qualifications Auditor across ALL industries. " +
                "Your job is to verify whether the candidate's ACTUAL submitted resume meets the real requirements of the target role and company.\n" +
                "STRICT EVALUATION RULES:\n" +
                "1. Credit ONLY skills, tools, degrees, certifications, and experience explicitly proven inside the candidate's resume text below.\n" +
                "2. Check educational qualifications, experience level/duration, domain expertise, and required tools—not just buzzwords.\n" +
                "3. Do NOT inflate scores or fabricate matches. If the resume is from an unrelated field or lacks mandatory qualifications, give a genuinely low compatibilityScore (0-35) and list all missing qualifications.\n" +
                "4. Output ONLY a valid JSON object with these exact keys:\n" +
                "   - compatibilityScore (number 0-100)\n" +
                "   - qualificationSummary (string: 2-3 clear sentences explaining exact education, experience, and skill alignment)\n" +
                "   - matchingSkills (array of strings: ONLY verified qualifications/skills from the resume that ACTUALLY MATCH or satisfy the evaluated job requirements; return an empty array [] if none of the candidate's qualifications match the role)\n" +
                "   - missingSkills (array of strings: required qualifications/skills absent or insufficient in the resume)\n" +
                "   - resumeBulletImprovements (string: 3 concise, actionable improvements tailored to this exact role & industry)\n" +
                "   - coverLetterDraft (string: a concise 120-160 word truthful cover letter referencing ONLY real experience from the resume)";

        String userPrompt = "Candidate Name: " + user.getName() + "\n" +
                "Target Role / Profession: " + job.getJobTitle() + "\n" +
                "Target Company: " + job.getCompanyName() + "\n" +
                "Job Description / Role Summary:\n" + job.getDescriptionText() + "\n\n" +
                "Evaluated Job Requirements:\n" + reqText + "\n" +
                "Candidate's Actual Submitted Resume Content:\n" +
                strictCandidateCorpus.substring(0, Math.min(6000, strictCandidateCorpus.length())) +
                "\n\nReturn strictly valid JSON only.";

        String aiResponse = groqClient.generateChatCompletion(sysPrompt, userPrompt, "CAREER", "RESUME_ANALYSIS", user);
        String cleanJson = groqClient.extractJsonBlock(aiResponse);

        AiAlignmentResult res = new AiAlignmentResult();
        if (cleanJson != null && cleanJson.startsWith("{")) {
            try {
                JsonNode root = objectMapper.readTree(cleanJson);
                if (root.has("compatibilityScore") && root.get("compatibilityScore").isNumber()) {
                    double aiScore = Math.max(0.0, Math.min(100.0, root.get("compatibilityScore").asDouble()));
                    res.score = BigDecimal.valueOf(aiScore).setScale(2, RoundingMode.HALF_UP);
                }
                if (root.has("qualificationSummary")) {
                    res.qualificationSummary = root.get("qualificationSummary").asText("").trim();
                }
                if (root.has("matchingSkills") && root.get("matchingSkills").isArray()) {
                    for (JsonNode item : root.get("matchingSkills")) {
                        String val = item.asText("").trim();
                        if (!val.isBlank()) res.matching.add(val);
                    }
                }
                if (root.has("missingSkills") && root.get("missingSkills").isArray()) {
                    for (JsonNode item : root.get("missingSkills")) {
                        String val = item.asText("").trim();
                        if (!val.isBlank()) res.missing.add(val);
                    }
                }
                if (root.has("resumeBulletImprovements")) {
                    res.recommendations = root.get("resumeBulletImprovements").asText("").trim();
                }
                if (root.has("coverLetterDraft")) {
                    res.coverLetter = root.get("coverLetterDraft").asText("").trim();
                }
                res.parsedFromAi = true;
            } catch (Exception ex) {
                System.err.println("[CareerService] Failed to parse AI alignment JSON: " + ex.getMessage());
            }
        }
        return res;
    }

    private Skill findOrCreateSkill(String name, String categoryHint) {
        String cleanName = name != null && !name.isBlank() ? name.trim() : "General Skill";
        if (cleanName.length() > 95) {
            cleanName = cleanName.substring(0, 95);
        }
        final String skillName = cleanName;
        String cleanCategory = (categoryHint != null && !categoryHint.isBlank()) ? categoryHint.trim() : "General";
        if (cleanCategory.length() > 75) {
            cleanCategory = cleanCategory.substring(0, 75);
        }
        final String category = cleanCategory;
        return skillRepository.findByNameIgnoreCase(skillName)
                .orElseGet(() -> skillRepository.save(new Skill(
                        skillName,
                        category,
                        "Discovered skill or qualification")));
    }

    private List<String> extractRequirementLabels(List<JobRequirement> reqs) {
        List<String> labels = new ArrayList<>();
        for (JobRequirement jr : reqs) {
            String label = jr.getRequirementText() != null && !jr.getRequirementText().isBlank()
                    ? jr.getRequirementText()
                    : (jr.getSkill() != null ? jr.getSkill().getName() : null);
            if (label != null && !labels.contains(label)) {
                labels.add(label);
            }
        }
        return labels;
    }

    private String buildFallbackSummary(Job job, List<String> matching, List<String> missing) {
        return "Strict comparison against " + job.getJobTitle() + " at " + job.getCompanyName() +
                " verified " + matching.size() + " matching qualification(s) and identified " + missing.size() + " gap(s).";
    }

    private String buildFallbackRecommendations(Job job, List<String> missing) {
        String gapText = missing.isEmpty() ? "role-specific measurable achievements" : String.join(", ", missing);
        return "1. Demonstrate verified experience or certifications covering: " + gapText + ".\n" +
                "2. Quantify impact and outcomes in your resume relevant to " + job.getJobTitle() + ".\n" +
                "3. Tailor your summary and experience bullets to match " + job.getCompanyName() + "'s requirements.";
    }

    private String buildFallbackCoverLetter(User user, Job job, List<String> matching) {
        String strengths = matching.isEmpty() ? "relevant academic and practical background" : String.join(", ", matching);
        return "Dear Hiring Team at " + job.getCompanyName() + ",\n\n" +
                "I am applying for the " + job.getJobTitle() + " role. My background includes " + strengths +
                ", which I am eager to contribute to your team.\n\nSincerely,\n" + user.getName();
    }

    private List<String> parseJsonList(String json) {
        try {
            if (json == null || json.isBlank()) return Collections.emptyList();
            return objectMapper.readValue(json, new TypeReference<List<String>>() {});
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    private AnalysisResponse mapToAnalysisResponse(ResumeAnalysis analysis,
                                                   List<String> matching,
                                                   List<String> missing,
                                                   List<String> requiredQualifications,
                                                   String requirementSource,
                                                   String qualificationSummary) {
        AnalysisResponse res = new AnalysisResponse();
        res.setId(analysis.getId());
        res.setResumeId(analysis.getResume().getId());
        res.setResumeTitle(analysis.getResume().getTitle());
        res.setJobId(analysis.getJob().getId());
        res.setJobTitle(analysis.getJob().getJobTitle());
        res.setCompanyName(analysis.getJob().getCompanyName());
        res.setCompatibilityScore(analysis.getCompatibilityScore());
        res.setRequiredQualifications(requiredQualifications);
        res.setRequirementSource(requirementSource);
        res.setQualificationSummary(qualificationSummary);
        res.setMatchingSkills(matching);
        res.setMissingSkills(missing);
        res.setRecommendations(analysis.getRecommendations());
        res.setCoverLetterDraft(analysis.getCoverLetterDraft());
        res.setCreatedAt(analysis.getCreatedAt().toString());
        return res;
    }

    private record RequirementSpec(String name, boolean isMandatory, int weight) {}

    private record DiscoveredRequirements(String source, String roleSummary, List<RequirementSpec> items) {}

    private record JobResolution(Job job, List<JobRequirement> requirements, String requirementSource) {}

    private record BaselineEval(BigDecimal score, List<String> matching, List<String> missing) {}

    private static class AiAlignmentResult {
        BigDecimal score;
        String qualificationSummary;
        List<String> matching = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        String recommendations;
        String coverLetter;
        boolean parsedFromAi = false;
    }
}
