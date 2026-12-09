package com.udaan.skills.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.udaan.ai.client.GroqClient;
import com.udaan.career.entity.JobRequirement;
import com.udaan.career.repository.JobRepository;
import com.udaan.career.repository.JobRequirementRepository;
import com.udaan.config.CacheConfig;
import com.udaan.profile.entity.User;
import com.udaan.profile.repository.UserRepository;
import com.udaan.skills.dto.SkillDtos.*;
import com.udaan.skills.entity.*;
import com.udaan.skills.repository.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;

@Service
public class SkillService {

    private final SkillRepository skillRepository;
    private final UserSkillRepository userSkillRepository;
    private final LearningRoadmapRepository roadmapRepository;
    private final RoadmapMilestoneRepository milestoneRepository;
    private final ProjectRepository projectRepository;
    private final UserRepository userRepository;
    private final JobRepository jobRepository;
    private final JobRequirementRepository jobRequirementRepository;
    private final GroqClient groqClient;
    private final ObjectMapper objectMapper;
    private final CacheManager cacheManager;

    public SkillService(SkillRepository skillRepository,
                        UserSkillRepository userSkillRepository,
                        LearningRoadmapRepository roadmapRepository,
                        RoadmapMilestoneRepository milestoneRepository,
                        ProjectRepository projectRepository,
                        UserRepository userRepository,
                        JobRepository jobRepository,
                        JobRequirementRepository jobRequirementRepository,
                        GroqClient groqClient,
                        ObjectMapper objectMapper) {
        this(skillRepository, userSkillRepository, roadmapRepository, milestoneRepository,
                projectRepository, userRepository, jobRepository, jobRequirementRepository,
                groqClient, objectMapper, null);
    }

    @Autowired
    public SkillService(SkillRepository skillRepository,
                        UserSkillRepository userSkillRepository,
                        LearningRoadmapRepository roadmapRepository,
                        RoadmapMilestoneRepository milestoneRepository,
                        ProjectRepository projectRepository,
                        UserRepository userRepository,
                        JobRepository jobRepository,
                        JobRequirementRepository jobRequirementRepository,
                        GroqClient groqClient,
                        ObjectMapper objectMapper,
                        CacheManager cacheManager) {
        this.skillRepository = skillRepository;
        this.userSkillRepository = userSkillRepository;
        this.roadmapRepository = roadmapRepository;
        this.milestoneRepository = milestoneRepository;
        this.projectRepository = projectRepository;
        this.userRepository = userRepository;
        this.jobRepository = jobRepository;
        this.jobRequirementRepository = jobRequirementRepository;
        this.groqClient = groqClient;
        this.objectMapper = objectMapper;
        this.cacheManager = cacheManager;
    }

    @SuppressWarnings("unchecked")
    public List<Skill> getAllSkills() {
        if (cacheManager != null) {
            Cache cache = cacheManager.getCache(CacheConfig.CACHE_SKILLS_CATALOG);
            if (cache != null) {
                List<Skill> cached = cache.get("all", List.class);
                if (cached != null) return cached;
                List<Skill> fresh = Collections.unmodifiableList(skillRepository.findAll());
                cache.put("all", fresh);
                return fresh;
            }
        }
        return skillRepository.findAll();
    }

    private void evictSkillsCatalog() {
        if (cacheManager != null) {
            Cache cache = cacheManager.getCache(CacheConfig.CACHE_SKILLS_CATALOG);
            if (cache != null) cache.evict("all");
        }
    }

    public List<UserSkill> getUserSkills(Long userId) {
        return userSkillRepository.findByUserId(userId);
    }

    @Transactional
    public UserSkill addOrUpdateUserSkill(Long userId, UserSkillRequest req) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("User not found: " + userId));

        Skill skill = skillRepository.findByNameIgnoreCase(req.getSkillName())
                .orElseGet(() -> {
                    Skill saved = skillRepository.save(new Skill(req.getSkillName(), req.getCategory(), "Custom skill"));
                    evictSkillsCatalog();
                    return saved;
                });

        Optional<UserSkill> existing = userSkillRepository.findByUserIdAndSkillId(userId, skill.getId());
        UserSkill us;
        if (existing.isPresent()) {
            us = existing.get();
            us.setProficiencyLevel(UserSkill.ProficiencyLevel.valueOf(req.getProficiencyLevel()));
            us.setEvidenceSource(UserSkill.EvidenceSource.valueOf(req.getEvidenceSource()));
            us.setEvidenceDescription(req.getEvidenceDescription());
            us.setAssessedAt(LocalDateTime.now());
        } else {
            us = new UserSkill(user, skill,
                    UserSkill.ProficiencyLevel.valueOf(req.getProficiencyLevel()),
                    UserSkill.EvidenceSource.valueOf(req.getEvidenceSource()),
                    req.getEvidenceDescription());
        }
        return userSkillRepository.save(us);
    }

    public SkillGapResponse detectSkillGaps(Long userId, Long jobId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("User not found: " + userId));

        List<UserSkill> userSkills = userSkillRepository.findByUserId(userId);
        Map<String, UserSkill> userSkillMap = new HashMap<>();
        for (UserSkill us : userSkills) {
            userSkillMap.put(us.getSkill().getName().toLowerCase(), us);
        }

        List<String> demonstrated = new ArrayList<>();
        List<String> partial = new ArrayList<>();
        List<String> criticalGaps = new ArrayList<>();

        if (jobId != null) {
            List<JobRequirement> reqs = jobRequirementRepository.findByJobId(jobId);
            for (JobRequirement jr : reqs) {
                String skillName = jr.getSkill() != null ? jr.getSkill().getName() : jr.getRequirementText();
                UserSkill us = userSkillMap.get(skillName.toLowerCase());
                if (us != null) {
                    if (us.getProficiencyLevel() == UserSkill.ProficiencyLevel.ADVANCED ||
                        us.getProficiencyLevel() == UserSkill.ProficiencyLevel.INTERMEDIATE) {
                        demonstrated.add(skillName);
                    } else {
                        partial.add(skillName);
                    }
                } else {
                    criticalGaps.add(skillName);
                }
            }
        } else {
            List<com.udaan.career.entity.Job> recentJobs = jobRepository.findByUserIdOrderByCreatedAtDesc(userId);
            List<String> targetExpected = new ArrayList<>();
            if (!recentJobs.isEmpty()) {
                List<JobRequirement> reqs = jobRequirementRepository.findByJobId(recentJobs.get(0).getId());
                for (JobRequirement jr : reqs) {
                    targetExpected.add(jr.getSkill() != null ? jr.getSkill().getName() : jr.getRequirementText());
                }
            }
            if (targetExpected.isEmpty() && user.getTargetRole() != null && !user.getTargetRole().isBlank()) {
                String normalizedRoleKey = user.getTargetRole().trim().toLowerCase();
                Cache roleCache = cacheManager != null ? cacheManager.getCache(CacheConfig.CACHE_ROLE_COMPETENCIES) : null;
                @SuppressWarnings("unchecked")
                List<String> cachedRoles = roleCache != null ? roleCache.get(normalizedRoleKey, List.class) : null;

                if (cachedRoles != null && !cachedRoles.isEmpty()) {
                    targetExpected.addAll(cachedRoles);
                } else {
                    String aiResp = groqClient.generateChatCompletion(
                            "List 6 essential core competencies required for the role '" + user.getTargetRole() + "' in ANY industry. Return ONLY a JSON array of strings.",
                            "Role: " + user.getTargetRole(),
                            "SKILL", "ROLE_COMPETENCY_LOOKUP", user);
                    String clean = groqClient.extractJsonBlock(aiResp);
                    if (clean != null && clean.startsWith("[")) {
                        try {
                            JsonNode arr = objectMapper.readTree(clean);
                            for (JsonNode n : arr) {
                                String val = n.asText("").trim();
                                if (!val.isBlank()) targetExpected.add(val);
                            }
                            if (roleCache != null && !targetExpected.isEmpty()) {
                                roleCache.put(normalizedRoleKey, List.copyOf(targetExpected));
                            }
                        } catch (Exception ignored) {}
                    }
                }
            }

            for (String exp : targetExpected) {
                UserSkill us = userSkillMap.get(exp.toLowerCase());
                if (us != null) {
                    demonstrated.add(exp);
                } else {
                    criticalGaps.add(exp);
                }
            }
        }

        SkillGapResponse response = new SkillGapResponse();
        response.setTargetRole(user.getTargetRole());
        response.setJobId(jobId);
        response.setDemonstratedSkills(demonstrated);
        response.setPartialSkills(partial);
        response.setCriticalGaps(criticalGaps);
        response.setTotalGaps(criticalGaps.size() + partial.size());
        return response;
    }

    public List<RoadmapResponse> getUserRoadmaps(Long userId) {
        List<LearningRoadmap> roadmaps = roadmapRepository.findByUserIdOrderByCreatedAtDesc(userId);
        List<RoadmapResponse> result = new ArrayList<>();
        for (LearningRoadmap r : roadmaps) {
            result.add(buildRoadmapResponse(r));
        }
        return result;
    }

    @Transactional
    public RoadmapResponse generateRoadmap(Long userId, RoadmapRequest req) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("User not found: " + userId));

        String targetRole = truncate(req.getTargetRole() != null ? req.getTargetRole() : user.getTargetRole(), 145);
        SkillGapResponse gaps = detectSkillGaps(userId, req.getJobId());

        String title = truncate("Personalized Mastery Plan: " + targetRole, 195);
        String desc = "Structured curriculum tailored to bridge identified competency gaps in " +
                String.join(", ", gaps.getCriticalGaps());

        LearningRoadmap roadmap = new LearningRoadmap(user, targetRole, title, desc);
        roadmapRepository.save(roadmap);

        // Try generating milestones via Groq across any profession
        String sysPrompt = "You are an expert Mentor and Curriculum Designer for the profession '" + targetRole + "'. Return a JSON array of 4 ordered learning milestones strictly tailored to '" + targetRole + "' across whatever domain it belongs to (business, healthcare, law, design, marketing, finance, engineering, etc.). Format strictly as a JSON array of objects with keys: title, conceptExplanation, stepOrder, estimatedHours, practiceTask, skillName.";
        String userPrompt = "Target Role: " + targetRole + "\n" +
                "Missing Skills: " + String.join(", ", gaps.getCriticalGaps()) + "\n" +
                "Partial Skills: " + String.join(", ", gaps.getPartialSkills()) + "\n" +
                "Return JSON array only.";

        String aiResp = groqClient.generateChatCompletion(sysPrompt, userPrompt, "SKILL", "ROADMAP_GENERATION", user);
        String cleanJson = groqClient.extractJsonBlock(aiResp);

        boolean parsedAiMilestones = false;
        if (cleanJson != null && cleanJson.startsWith("[")) {
            try {
                JsonNode arrayNode = objectMapper.readTree(cleanJson);
                for (JsonNode item : arrayNode) {
                    String mTitle = item.path("title").asText("Core Competency Study");
                    String mConcept = item.path("conceptExplanation").asText("In-depth study of foundational principles.");
                    int mStep = item.path("stepOrder").asInt(1);
                    int mHours = item.path("estimatedHours").asInt(8);
                    String mTask = item.path("practiceTask").asText("Complete a practical case study.");
                    String mSkillName = item.path("skillName").asText(targetRole);

                    Skill skill = findOrCreateSkill(mSkillName, "General", "Roadmap skill");

                    RoadmapMilestone rm = new RoadmapMilestone(roadmap, skill, truncate(mTitle, 250), mStep, mHours, mConcept, mTask);
                    milestoneRepository.save(rm);
                }
                parsedAiMilestones = true;
            } catch (Exception ignored) {}
        }

        if (!parsedAiMilestones) {
            List<String> skillsToTeach = new ArrayList<>(gaps.getCriticalGaps());
            if (skillsToTeach.isEmpty()) {
                skillsToTeach.addAll(List.of(
                        targetRole + " Core Foundations",
                        "Applied Case Studies in " + targetRole,
                        "Industry Tools & Workflows for " + targetRole,
                        "Portfolio & Real-World Execution"
                ));
            }

            int step = 1;
            for (String sName : skillsToTeach.subList(0, Math.min(4, skillsToTeach.size()))) {
                Skill skill = findOrCreateSkill(sName, "General", "Discovered skill");

                String concept = "Master the core frameworks, standards, and practical decision-making principles of " + sName + ".";
                String task = "Complete a documented portfolio case study demonstrating applied proficiency in " + sName + " for " + targetRole + ".";

                RoadmapMilestone rm = new RoadmapMilestone(roadmap, skill, truncate("Mastering " + sName, 250), step, 8 + (step * 2), concept, task);
                milestoneRepository.save(rm);
                step++;
            }
        }

        // Recommend associated practical capstone tailored to role
        String projTitle = truncate("Applied Portfolio Capstone: " + targetRole, 195);
        String projDesc = "Real-world case study and practical portfolio project demonstrating core competencies required for " + targetRole + ".";
        String rawTechs = gaps.getCriticalGaps().isEmpty() ? targetRole : String.join(", ", gaps.getCriticalGaps());
        String projTechs = truncate(rawTechs, 295);

        Project project = new Project(user, roadmap,
                projTitle,
                projDesc,
                projTechs,
                Project.ProjectStatus.PLANNED);
        projectRepository.save(project);

        return buildRoadmapResponse(roadmap);
    }

    private Skill findOrCreateSkill(String rawName, String category, String description) {
        String cleanName = truncate(rawName != null && !rawName.isBlank() ? rawName.trim() : "General Competency", 95);
        return skillRepository.findByNameIgnoreCase(cleanName)
                .orElseGet(() -> {
                    Skill saved = skillRepository.save(new Skill(cleanName, truncate(category, 75), truncate(description, 490)));
                    evictSkillsCatalog();
                    return saved;
                });
    }

    private String truncate(String val, int maxLen) {
        if (val == null) return "";
        String trimmed = val.trim();
        return trimmed.length() <= maxLen ? trimmed : trimmed.substring(0, maxLen - 3) + "...";
    }

    @Transactional
    public RoadmapResponse updateMilestoneStatus(Long milestoneId, String status) {
        RoadmapMilestone milestone = milestoneRepository.findById(milestoneId)
                .orElseThrow(() -> new IllegalArgumentException("Milestone not found: " + milestoneId));

        RoadmapMilestone.MilestoneStatus mStatus = RoadmapMilestone.MilestoneStatus.valueOf(status);
        milestone.setStatus(mStatus);
        if (mStatus == RoadmapMilestone.MilestoneStatus.COMPLETED) {
            milestone.setCompletedAt(LocalDateTime.now());
        } else {
            milestone.setCompletedAt(null);
        }
        milestoneRepository.save(milestone);

        // Calculate progress percentage deterministically
        LearningRoadmap roadmap = milestone.getRoadmap();
        Long total = milestoneRepository.countByRoadmapId(roadmap.getId());
        Long completed = milestoneRepository.countByRoadmapIdAndStatus(roadmap.getId(), RoadmapMilestone.MilestoneStatus.COMPLETED);

        if (total > 0 && total.equals(completed)) {
            roadmap.setStatus(LearningRoadmap.RoadmapStatus.COMPLETED);
            roadmapRepository.save(roadmap);
        }

        return buildRoadmapResponse(roadmap);
    }

    public List<Project> getUserProjects(Long userId) {
        return projectRepository.findByUserIdOrderByCreatedAtDesc(userId);
    }

    @Transactional
    public Project saveProject(Long userId, Project project) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("User not found: " + userId));
        project.setUser(user);
        return projectRepository.save(project);
    }

    private RoadmapResponse buildRoadmapResponse(LearningRoadmap roadmap) {
        List<RoadmapMilestone> milestones = milestoneRepository.findByRoadmapIdOrderByStepOrderAsc(roadmap.getId());
        int total = milestones.size();
        int completed = 0;
        int totalHours = 0;

        List<MilestoneDto> dtos = new ArrayList<>();
        for (RoadmapMilestone m : milestones) {
            if (m.getStatus() == RoadmapMilestone.MilestoneStatus.COMPLETED) completed++;
            totalHours += (m.getEstimatedHours() != null ? m.getEstimatedHours() : 5);

            MilestoneDto d = new MilestoneDto();
            d.setId(m.getId());
            d.setTitle(m.getTitle());
            d.setSkillName(m.getSkill() != null ? m.getSkill().getName() : "General");
            d.setStepOrder(m.getStepOrder());
            d.setEstimatedHours(m.getEstimatedHours());
            d.setStatus(m.getStatus().name());
            d.setConceptExplanation(m.getConceptExplanation());
            d.setPracticeTask(m.getPracticeTask());
            d.setCompletedAt(m.getCompletedAt() != null ? m.getCompletedAt().toString() : null);
            dtos.add(d);
        }

        double progress = total > 0 ? ((double) completed / total) * 100.0 : 0.0;

        RoadmapResponse res = new RoadmapResponse();
        res.setId(roadmap.getId());
        res.setTitle(roadmap.getTitle());
        res.setTargetRole(roadmap.getTargetRole());
        res.setDescription(roadmap.getDescription());
        res.setStatus(roadmap.getStatus().name());
        res.setProgressPercentage(Math.round(progress * 10.0) / 10.0);
        res.setTotalHours(totalHours);
        res.setMilestones(dtos);
        return res;
    }
}
