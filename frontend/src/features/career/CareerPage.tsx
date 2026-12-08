import React, { useState, useEffect, useRef } from 'react';
import { apiClient } from '../../services/apiClient';
import type { Resume, Job, ResumeAnalysis, Application, ApplicationStatus } from '../../types';
import {
  IconCheck,
  IconAlertCircle,
  IconSparkles,
  IconCopy,
  IconFileText,
  IconPlus,
  IconTrash,
  IconInfoCircle,
} from '../../components/brand/Icons';
import { Card, CardHeader } from '../../components/ui/Card';
import { Button } from '../../components/ui/Button';
import { Badge } from '../../components/ui/Badge';
import { Skeleton } from '../../components/ui/EmptyState';
import { Input, Textarea } from '../../components/ui/Input';

interface ExperienceItem {
  role: string;
  organization: string;
  duration: string;
  highlights: string;
}

interface EducationItem {
  degree: string;
  institution: string;
  year: string;
}

const emptyExperience = (): ExperienceItem => ({
  role: '',
  organization: '',
  duration: '',
  highlights: '',
});

const emptyEducation = (): EducationItem => ({
  degree: '',
  institution: '',
  year: '',
});

const SOURCE_LABELS: Record<string, { label: string; variant: 'forest' | 'saffron' | 'neutral' }> = {
  JOB_DESCRIPTION: { label: 'Exact Job Description', variant: 'forest' },
  COMPANY_SPECIFIC: { label: 'Company-Specific Standards', variant: 'forest' },
  INDUSTRY_STANDARD_FALLBACK: { label: 'Industry-Standard Role Requirements', variant: 'saffron' },
  USER_SPECIFIED: { label: 'User Specified Requirements', variant: 'neutral' },
  SAVED_JOB: { label: 'Saved Job Record', variant: 'neutral' },
};

export const CareerPage: React.FC = () => {
  const [resumes, setResumes] = useState<Resume[]>([]);
  const [jobs, setJobs] = useState<Job[]>([]);
  const [selectedResumeId, setSelectedResumeId] = useState<number | null>(null);
  const [selectedJobId, setSelectedJobId] = useState<number | null>(null);
  const [analysisResult, setAnalysisResult] = useState<ResumeAnalysis | null>(null);
  const [history, setHistory] = useState<ResumeAnalysis[]>([]);
  const [applications, setApplications] = useState<Application[]>([]);

  const [isAnalyzing, setIsAnalyzing] = useState(false);
  const [isUploadingPdf, setIsUploadingPdf] = useState(false);
  const [isLoading, setIsLoading] = useState(true);
  const [copiedCoverLetter, setCopiedCoverLetter] = useState(false);
  const [activeTab, setActiveTab] = useState<'analyzer' | 'applications' | 'history'>('analyzer');
  const [uploadError, setUploadError] = useState<string | null>(null);
  const [analysisError, setAnalysisError] = useState<string | null>(null);

  // Resume source mode: 'pdf' | 'manual' | 'saved'
  const [resumeMode, setResumeMode] = useState<'pdf' | 'manual' | 'saved'>('pdf');
  const [uploadedResume, setUploadedResume] = useState<Resume | null>(null);
  const [pdfTitle, setPdfTitle] = useState('');
  const [isDragging, setIsDragging] = useState(false);
  const fileInputRef = useRef<HTMLInputElement | null>(null);

  // Structured Manual Resume Builder fields (zero hardcoded defaults)
  const [candidateName, setCandidateName] = useState('');
  const [manualHeadline, setManualHeadline] = useState('');
  const [manualSummary, setManualSummary] = useState('');
  const [educationList, setEducationList] = useState<EducationItem[]>([emptyEducation()]);
  const [experienceList, setExperienceList] = useState<ExperienceItem[]>([emptyExperience()]);
  const [manualSkills, setManualSkills] = useState('');
  const [manualCertifications, setManualCertifications] = useState('');
  const [manualProjects, setManualProjects] = useState('');

  // Target job mode & inputs (zero hardcoded dummy values)
  const [jobMode, setJobMode] = useState<'custom' | 'saved'>('custom');
  const [targetCompany, setTargetCompany] = useState('');
  const [targetRole, setTargetRole] = useState('');
  const [targetJobDesc, setTargetJobDesc] = useState('');
  const [optionalRequirements, setOptionalRequirements] = useState('');

  const [activeUserId, setActiveUserId] = useState<number>(() => Number(localStorage.getItem('udaan_user_id') || '1'));

  const loadInitialData = async (uid: number) => {
    setIsLoading(true);
    try {
      const [resumesData, jobsData, historyData, appsData, profileData] = await Promise.all([
        apiClient.get<Resume[]>(`/resumes?userId=${uid}`),
        apiClient.get<Job[]>(`/jobs?userId=${uid}`),
        apiClient.get<ResumeAnalysis[]>(`/career/analyses?userId=${uid}`),
        apiClient.get<Application[]>(`/applications?userId=${uid}`),
        apiClient.get<any>(`/profile?userId=${uid}`).catch(() => null),
      ]);

      setResumes(resumesData);
      setJobs(jobsData);
      setHistory(historyData);
      setApplications(appsData);

      if (profileData) {
        if (profileData.name) setCandidateName(profileData.name);
        if (profileData.targetRole) {
          setTargetRole((prev) => prev || profileData.targetRole);
        }
      }

      if (resumesData.length > 0) {
        setSelectedResumeId(resumesData[0].id);
      } else {
        setSelectedResumeId(null);
      }

      if (jobsData.length > 0) {
        setSelectedJobId(jobsData[0].id);
      } else {
        setSelectedJobId(null);
      }

      if (historyData.length > 0) {
        setAnalysisResult(historyData[0]);
      } else {
        setAnalysisResult(null);
      }
    } catch (err) {
      console.error('Failed to load career data:', err);
    } finally {
      setIsLoading(false);
    }
  };

  useEffect(() => {
    loadInitialData(activeUserId);
    const handleUserChanged = () => {
      const newUid = Number(localStorage.getItem('udaan_user_id') || '1');
      setActiveUserId(newUid);
      setUploadedResume(null);
      setUploadError(null);
      setAnalysisError(null);
      loadInitialData(newUid);
    };
    window.addEventListener('udaan_user_changed', handleUserChanged);
    return () => window.removeEventListener('udaan_user_changed', handleUserChanged);
  }, []);

  const handlePdfFileUpload = async (file: File) => {
    setUploadError(null);
    if (!file.name.toLowerCase().endsWith('.pdf') && file.type !== 'application/pdf') {
      setUploadError('Please attach a valid PDF (.pdf) resume file.');
      return;
    }

    setIsUploadingPdf(true);
    try {
      const formData = new FormData();
      formData.append('file', file);
      if (pdfTitle.trim()) {
        formData.append('title', pdfTitle.trim());
      }
      const saved = await apiClient.postForm<Resume>(`/resumes/upload?userId=${activeUserId}`, formData);
      setUploadedResume(saved);
      setSelectedResumeId(saved.id);
      const updatedResumes = await apiClient.get<Resume[]>(`/resumes?userId=${activeUserId}`);
      setResumes(updatedResumes);
    } catch (err: any) {
      setUploadError(err.message || 'Failed to parse PDF resume.');
    } finally {
      setIsUploadingPdf(false);
    }
  };

  const buildStructuredManualResume = (): string => {
    const sections: string[] = [];
    if (candidateName.trim()) {
      sections.push(`CANDIDATE: ${candidateName.trim()}`);
    }
    if (manualHeadline.trim()) {
      sections.push(`PROFESSION / HEADLINE: ${manualHeadline.trim()}`);
    }
    if (manualSummary.trim()) {
      sections.push(`PROFESSIONAL SUMMARY:\n${manualSummary.trim()}`);
    }

    const validEdus = educationList.filter((e) => e.degree.trim() || e.institution.trim());
    if (validEdus.length > 0) {
      const lines = validEdus.map((e) => {
        const parts = [e.degree.trim(), e.institution.trim(), e.year.trim()].filter(Boolean);
        return `- ${parts.join(' | ')}`;
      });
      sections.push(`EDUCATION:\n${lines.join('\n')}`);
    }

    const validExps = experienceList.filter(
      (ex) => ex.role.trim() || ex.organization.trim() || ex.highlights.trim()
    );
    if (validExps.length > 0) {
      const blocks = validExps.map((ex) => {
        const header = [ex.role.trim(), ex.organization.trim(), ex.duration.trim()].filter(Boolean).join(' — ');
        return ex.highlights.trim() ? `- ${header}\n  ${ex.highlights.trim()}` : `- ${header}`;
      });
      sections.push(`WORK & PRACTICAL EXPERIENCE:\n${blocks.join('\n')}`);
    }

    if (manualSkills.trim()) {
      sections.push(`SKILLS & CORE COMPETENCIES:\n${manualSkills.trim()}`);
    }

    if (manualCertifications.trim()) {
      sections.push(`CERTIFICATIONS & LICENSES:\n${manualCertifications.trim()}`);
    }

    if (manualProjects.trim()) {
      sections.push(`PROJECTS, PORTFOLIO & ACHIEVEMENTS:\n${manualProjects.trim()}`);
    }

    return sections.join('\n\n');
  };

  const handleRunAnalysis = async () => {
    setAnalysisError(null);
    const payload: Record<string, any> = {};

    if (resumeMode === 'pdf') {
      if (!uploadedResume) {
        setAnalysisError('Please attach and parse a PDF resume first, or switch to the Manual Resume Builder.');
        return;
      }
      payload.resumeId = uploadedResume.id;
    } else if (resumeMode === 'manual') {
      const formattedText = buildStructuredManualResume();
      if (formattedText.trim().length < 25) {
        setAnalysisError('Please fill out at least your profession/education, experience, or skills in the Manual Resume Builder.');
        return;
      }
      payload.customResumeTitle = manualHeadline.trim()
        ? `${manualHeadline.trim()} (Manual Resume)`
        : 'Manual Structured Resume';
      payload.customResumeText = formattedText;
      if (candidateName.trim()) payload.candidateName = candidateName.trim();
      const firstEdu = educationList.find((e) => e.degree.trim());
      if (firstEdu) {
        payload.education = [firstEdu.degree.trim(), firstEdu.institution.trim()].filter(Boolean).join(' - ');
      }
      const firstExp = experienceList.find((ex) => ex.role.trim());
      if (firstExp) {
        payload.experienceLevel = [firstExp.role.trim(), firstExp.duration.trim()].filter(Boolean).join(' · ');
      }
      if (manualSkills.trim()) payload.userDeclaredSkills = manualSkills.trim();
    } else {
      if (!selectedResumeId) {
        setAnalysisError('No saved resume selected. Upload a PDF or create one manually first.');
        return;
      }
      payload.resumeId = selectedResumeId;
    }

    if (jobMode === 'custom') {
      if (!targetRole.trim()) {
        setAnalysisError('Please enter the Target Profession / Role you are applying for.');
        return;
      }
      payload.customJobTitle = targetRole.trim();
      if (targetCompany.trim()) payload.customCompanyName = targetCompany.trim();
      if (targetJobDesc.trim()) payload.customJobDescription = targetJobDesc.trim();
      if (optionalRequirements.trim()) {
        payload.customRequirements = optionalRequirements
          .split(',')
          .map((s) => s.trim())
          .filter(Boolean);
      }
    } else {
      if (!selectedJobId) {
        setAnalysisError('No saved job selected. Switch to Target Company & Role to analyze against a new opportunity.');
        return;
      }
      payload.jobId = selectedJobId;
    }

    setIsAnalyzing(true);
    try {
      const result = await apiClient.post<ResumeAnalysis>(`/career/analyze?userId=${activeUserId}`, payload);
      setAnalysisResult(result);

      const [updatedHistory, updatedResumes, updatedJobs] = await Promise.all([
        apiClient.get<ResumeAnalysis[]>(`/career/analyses?userId=${activeUserId}`),
        apiClient.get<Resume[]>(`/resumes?userId=${activeUserId}`),
        apiClient.get<Job[]>(`/jobs?userId=${activeUserId}`),
      ]);
      setHistory(updatedHistory);
      setResumes(updatedResumes);
      setJobs(updatedJobs);
      if (result.resumeId) setSelectedResumeId(result.resumeId);
      if (result.jobId) setSelectedJobId(result.jobId);
    } catch (err: any) {
      setAnalysisError(err.message || 'Analysis failed due to a server error.');
    } finally {
      setIsAnalyzing(false);
    }
  };

  const handleCopyCoverLetter = () => {
    if (analysisResult?.coverLetterDraft) {
      navigator.clipboard.writeText(analysisResult.coverLetterDraft);
      setCopiedCoverLetter(true);
      setTimeout(() => setCopiedCoverLetter(false), 2500);
    }
  };

  const handleStatusUpdate = async (appId: number, newStatus: ApplicationStatus) => {
    try {
      await apiClient.patch(`/applications/${appId}/status`, { status: newStatus });
      const updatedApps = await apiClient.get<Application[]>(`/applications?userId=${activeUserId}`);
      setApplications(updatedApps);
    } catch (err) {
      console.error('Failed to update application status:', err);
    }
  };

  const sourceInfo = analysisResult?.requirementSource
    ? SOURCE_LABELS[analysisResult.requirementSource] || { label: analysisResult.requirementSource, variant: 'neutral' as const }
    : null;

  return (
    <div className="space-y-6 font-sans">
      {/* Header */}
      <div className="flex flex-col md:flex-row md:items-center justify-between gap-4 pb-4 border-b border-neutral-border">
        <div>
          <span className="text-xs uppercase font-semibold tracking-wider text-forest">
            Module 1: Career Intelligence
          </span>
          <h1 className="text-2xl md:text-3xl font-serif font-bold text-charcoal mt-0.5">
            Resume Analysis &amp; Qualification Alignment
          </h1>
          <p className="text-sm text-neutral-muted mt-1">
            Attach a real PDF resume or build one manually across any profession, and evaluate strictly against real company or industry qualifications.
          </p>
        </div>

        {/* Tab switchers */}
        <div className="flex items-center gap-1.5 p-1 bg-white border border-neutral-border rounded-lg">
          <button
            onClick={() => setActiveTab('analyzer')}
            className={`px-3 py-1.5 text-xs font-semibold rounded-md transition-colors ${
              activeTab === 'analyzer'
                ? 'bg-forest text-white'
                : 'text-neutral-muted hover:text-charcoal'
            }`}
          >
            Alignment Studio
          </button>
          <button
            onClick={() => setActiveTab('applications')}
            className={`px-3 py-1.5 text-xs font-semibold rounded-md transition-colors ${
              activeTab === 'applications'
                ? 'bg-forest text-white'
                : 'text-neutral-muted hover:text-charcoal'
            }`}
          >
            Applications ({applications.length})
          </button>
          <button
            onClick={() => setActiveTab('history')}
            className={`px-3 py-1.5 text-xs font-semibold rounded-md transition-colors ${
              activeTab === 'history'
                ? 'bg-forest text-white'
                : 'text-neutral-muted hover:text-charcoal'
            }`}
          >
            History ({history.length})
          </button>
        </div>
      </div>

      {/* VIEW 1: ALIGNMENT STUDIO */}
      {activeTab === 'analyzer' && (
        <div className="grid grid-cols-1 lg:grid-cols-12 gap-6">
          {/* Left Column: Resume & Target Role Inputs */}
          <div className="lg:col-span-5 space-y-6">
            {/* CARD 1: CANDIDATE RESUME INPUT */}
            <Card>
              <CardHeader
                title="1. Candidate Resume"
                subtitle="Attach a real PDF resume, fill out structured sections, or pick a saved version"
              />

              {/* 3-Way Resume Mode Switcher */}
              <div className="grid grid-cols-3 gap-1 p-1 bg-ivory border border-neutral-border rounded-lg mb-4">
                <button
                  type="button"
                  onClick={() => setResumeMode('pdf')}
                  className={`py-1.5 px-2 text-xs font-semibold rounded-md transition-colors ${
                    resumeMode === 'pdf'
                      ? 'bg-white text-forest shadow-sm'
                      : 'text-neutral-muted hover:text-charcoal'
                  }`}
                >
                  Attach PDF
                </button>
                <button
                  type="button"
                  onClick={() => setResumeMode('manual')}
                  className={`py-1.5 px-2 text-xs font-semibold rounded-md transition-colors ${
                    resumeMode === 'manual'
                      ? 'bg-white text-forest shadow-sm'
                      : 'text-neutral-muted hover:text-charcoal'
                  }`}
                >
                  Manual Builder
                </button>
                <button
                  type="button"
                  onClick={() => setResumeMode('saved')}
                  className={`py-1.5 px-2 text-xs font-semibold rounded-md transition-colors ${
                    resumeMode === 'saved'
                      ? 'bg-white text-forest shadow-sm'
                      : 'text-neutral-muted hover:text-charcoal'
                  }`}
                >
                  Saved ({resumes.length})
                </button>
              </div>

              {resumeMode === 'pdf' && (
                <div className="space-y-3">
                  <Input
                    label="Resume Label (Optional)"
                    value={pdfTitle}
                    onChange={(e) => setPdfTitle(e.target.value)}
                    placeholder="e.g. 2026 Financial Analyst CV"
                  />

                  <div
                    onDragOver={(e) => {
                      e.preventDefault();
                      setIsDragging(true);
                    }}
                    onDragLeave={() => setIsDragging(false)}
                    onDrop={(e) => {
                      e.preventDefault();
                      setIsDragging(false);
                      const dropped = e.dataTransfer.files?.[0];
                      if (dropped) handlePdfFileUpload(dropped);
                    }}
                    onClick={() => fileInputRef.current?.click()}
                    className={`cursor-pointer rounded-xl border-2 border-dashed p-6 text-center transition-colors ${
                      isDragging
                        ? 'border-forest bg-forest-surface/60'
                        : 'border-neutral-border bg-ivory/60 hover:border-forest/60 hover:bg-ivory'
                    }`}
                  >
                    <input
                      ref={fileInputRef}
                      type="file"
                      accept=".pdf,application/pdf"
                      className="hidden"
                      onChange={(e) => {
                        const file = e.target.files?.[0];
                        if (file) handlePdfFileUpload(file);
                        e.target.value = '';
                      }}
                    />
                    <IconFileText size={28} className="mx-auto text-forest mb-2" />
                    <p className="text-sm font-semibold text-charcoal">
                      {isUploadingPdf ? 'Extracting text from PDF...' : 'Click to attach PDF or drag & drop'}
                    </p>
                    <p className="text-xs text-neutral-muted mt-1">
                      Supports text-based PDF resumes up to 10 MB. Stored automatically in MySQL.
                    </p>
                  </div>

                  {uploadError && (
                    <div className="p-3 rounded-lg bg-status-error-bg text-status-error border border-status-error/20 text-xs">
                      {uploadError}
                    </div>
                  )}

                  {uploadedResume && (
                    <div className="p-3.5 rounded-xl bg-forest-surface/50 border border-forest/25 space-y-2">
                      <div className="flex items-center justify-between gap-2">
                        <span className="text-xs font-semibold text-forest flex items-center gap-1.5">
                          <IconCheck size={14} />
                          Parsed &amp; Saved: {uploadedResume.title}
                        </span>
                        <Badge variant="forest" size="sm">
                          v{uploadedResume.versionNumber}
                        </Badge>
                      </div>
                      <div className="max-h-36 overflow-y-auto p-2.5 bg-white rounded border border-neutral-border/70 text-[11px] font-mono text-charcoal whitespace-pre-wrap leading-relaxed">
                        {uploadedResume.rawText}
                      </div>
                    </div>
                  )}
                </div>
              )}

              {resumeMode === 'manual' && (
                <div className="space-y-4">
                  {/* Profile & Summary */}
                  <div className="p-3 bg-ivory/60 rounded-xl border border-neutral-border space-y-2.5">
                    <span className="text-[11px] font-semibold uppercase tracking-wider text-forest block">
                      Profile &amp; Career Summary
                    </span>
                    <div className="grid grid-cols-1 sm:grid-cols-2 gap-2.5">
                      <Input
                        label="Full Name"
                        value={candidateName}
                        onChange={(e) => setCandidateName(e.target.value)}
                        placeholder="Your full name"
                      />
                      <Input
                        label="Current / Headline Profession"
                        value={manualHeadline}
                        onChange={(e) => setManualHeadline(e.target.value)}
                        placeholder="e.g. Chartered Accountant, Nurse, Designer"
                      />
                    </div>
                    <Textarea
                      label="Professional Summary"
                      rows={2}
                      value={manualSummary}
                      onChange={(e) => setManualSummary(e.target.value)}
                      placeholder="Brief overview of your background, strengths, and achievements..."
                    />
                  </div>

                  {/* Education */}
                  <div className="p-3 bg-ivory/60 rounded-xl border border-neutral-border space-y-2.5">
                    <div className="flex items-center justify-between">
                      <span className="text-[11px] font-semibold uppercase tracking-wider text-forest">
                        Education &amp; Academic Qualifications
                      </span>
                      <button
                        type="button"
                        onClick={() => setEducationList([...educationList, emptyEducation()])}
                        className="text-xs font-semibold text-forest hover:underline flex items-center gap-1"
                      >
                        <IconPlus size={12} /> Add
                      </button>
                    </div>
                    {educationList.map((edu, idx) => (
                      <div key={idx} className="p-2.5 bg-white rounded-lg border border-neutral-border/70 space-y-2">
                        <div className="flex items-center justify-between gap-2">
                          <span className="text-[11px] font-medium text-neutral-muted">Entry #{idx + 1}</span>
                          {educationList.length > 1 && (
                            <button
                              type="button"
                              onClick={() => setEducationList(educationList.filter((_, i) => i !== idx))}
                              className="text-status-error hover:opacity-80"
                              title="Remove education"
                            >
                              <IconTrash size={13} />
                            </button>
                          )}
                        </div>
                        <Input
                          label="Degree / Qualification"
                          value={edu.degree}
                          onChange={(e) => {
                            const next = [...educationList];
                            next[idx] = { ...next[idx], degree: e.target.value };
                            setEducationList(next);
                          }}
                          placeholder="e.g. B.Com, MBBS, B.Des, B.Tech, MBA"
                        />
                        <div className="grid grid-cols-3 gap-2">
                          <div className="col-span-2">
                            <Input
                              label="Institution / Board"
                              value={edu.institution}
                              onChange={(e) => {
                                const next = [...educationList];
                                next[idx] = { ...next[idx], institution: e.target.value };
                                setEducationList(next);
                              }}
                              placeholder="University or college name"
                            />
                          </div>
                          <Input
                            label="Year"
                            value={edu.year}
                            onChange={(e) => {
                              const next = [...educationList];
                              next[idx] = { ...next[idx], year: e.target.value };
                              setEducationList(next);
                            }}
                            placeholder="2025"
                          />
                        </div>
                      </div>
                    ))}
                  </div>

                  {/* Work Experience */}
                  <div className="p-3 bg-ivory/60 rounded-xl border border-neutral-border space-y-2.5">
                    <div className="flex items-center justify-between">
                      <span className="text-[11px] font-semibold uppercase tracking-wider text-forest">
                        Work &amp; Internship Experience
                      </span>
                      <button
                        type="button"
                        onClick={() => setExperienceList([...experienceList, emptyExperience()])}
                        className="text-xs font-semibold text-forest hover:underline flex items-center gap-1"
                      >
                        <IconPlus size={12} /> Add
                      </button>
                    </div>
                    {experienceList.map((exp, idx) => (
                      <div key={idx} className="p-2.5 bg-white rounded-lg border border-neutral-border/70 space-y-2">
                        <div className="flex items-center justify-between gap-2">
                          <span className="text-[11px] font-medium text-neutral-muted">Role #{idx + 1}</span>
                          {experienceList.length > 1 && (
                            <button
                              type="button"
                              onClick={() => setExperienceList(experienceList.filter((_, i) => i !== idx))}
                              className="text-status-error hover:opacity-80"
                              title="Remove experience"
                            >
                              <IconTrash size={13} />
                            </button>
                          )}
                        </div>
                        <div className="grid grid-cols-1 sm:grid-cols-2 gap-2">
                          <Input
                            label="Job Title / Role"
                            value={exp.role}
                            onChange={(e) => {
                              const next = [...experienceList];
                              next[idx] = { ...next[idx], role: e.target.value };
                              setExperienceList(next);
                            }}
                            placeholder="e.g. Audit Intern, Marketing Associate"
                          />
                          <Input
                            label="Organization"
                            value={exp.organization}
                            onChange={(e) => {
                              const next = [...experienceList];
                              next[idx] = { ...next[idx], organization: e.target.value };
                              setExperienceList(next);
                            }}
                            placeholder="Company or clinic name"
                          />
                        </div>
                        <Input
                          label="Duration"
                          value={exp.duration}
                          onChange={(e) => {
                            const next = [...experienceList];
                            next[idx] = { ...next[idx], duration: e.target.value };
                            setExperienceList(next);
                          }}
                          placeholder="e.g. Jun 2024 – Dec 2025 (1.5 years)"
                        />
                        <Textarea
                          label="Key Responsibilities & Quantified Results"
                          rows={2}
                          value={exp.highlights}
                          onChange={(e) => {
                            const next = [...experienceList];
                            next[idx] = { ...next[idx], highlights: e.target.value };
                            setExperienceList(next);
                          }}
                          placeholder="Describe real work performed, tools used, and measurable outcomes..."
                        />
                      </div>
                    ))}
                  </div>

                  {/* Skills, Certifications & Projects */}
                  <div className="p-3 bg-ivory/60 rounded-xl border border-neutral-border space-y-2.5">
                    <span className="text-[11px] font-semibold uppercase tracking-wider text-forest block">
                      Skills, Certifications &amp; Projects
                    </span>
                    <Input
                      label="Skills & Tools (Comma-separated)"
                      value={manualSkills}
                      onChange={(e) => setManualSkills(e.target.value)}
                      placeholder="e.g. Financial Modeling, Excel, Tally, Statutory Audit, Valuation"
                    />
                    <Input
                      label="Certifications / Licenses (Optional)"
                      value={manualCertifications}
                      onChange={(e) => setManualCertifications(e.target.value)}
                      placeholder="e.g. CFA Level 1, PMP, Bar Council Enrollment"
                    />
                    <Textarea
                      label="Projects / Research / Key Accomplishments (Optional)"
                      rows={2}
                      value={manualProjects}
                      onChange={(e) => setManualProjects(e.target.value)}
                      placeholder="Key deliverables, publications, or portfolio work..."
                    />
                  </div>
                </div>
              )}

              {resumeMode === 'saved' && (
                <div className="space-y-3">
                  {resumes.length > 0 ? (
                    <>
                      <div>
                        <label className="block text-xs font-semibold text-charcoal uppercase tracking-wider mb-1.5">
                          Select Saved Resume
                        </label>
                        <select
                          value={selectedResumeId || ''}
                          onChange={(e) => setSelectedResumeId(Number(e.target.value))}
                          className="w-full bg-ivory text-charcoal text-sm rounded-lg border border-neutral-border p-2.5 focus:outline-none focus:ring-2 focus:ring-forest/30 focus:border-forest"
                        >
                          {resumes.map((r) => (
                            <option key={r.id} value={r.id}>
                              {r.title} (v{r.versionNumber}){r.isActive ? ' · Active' : ''}
                            </option>
                          ))}
                        </select>
                      </div>
                      {selectedResumeId && (
                        <div className="max-h-40 overflow-y-auto p-3 bg-ivory rounded-lg text-xs text-charcoal font-mono whitespace-pre-wrap leading-relaxed border border-neutral-border/70">
                          {resumes.find((r) => r.id === selectedResumeId)?.rawText}
                        </div>
                      )}
                    </>
                  ) : (
                    <div className="p-4 rounded-xl bg-ivory border border-neutral-border text-xs text-neutral-muted text-center">
                      No saved resumes found for this account yet. Attach a PDF or use the Manual Builder to save your first real resume.
                    </div>
                  )}
                </div>
              )}
            </Card>

            {/* CARD 2: TARGET COMPANY & JOB OPPORTUNITY */}
            <Card>
              <CardHeader
                title="2. Target Company & Profession"
                subtitle="Enter the company & role you want to qualify for"
              />

              {jobs.length > 0 && (
                <div className="grid grid-cols-2 gap-1 p-1 bg-ivory border border-neutral-border rounded-lg mb-4">
                  <button
                    type="button"
                    onClick={() => setJobMode('custom')}
                    className={`py-1.5 text-xs font-semibold rounded-md transition-colors ${
                      jobMode === 'custom'
                        ? 'bg-white text-forest shadow-sm'
                        : 'text-neutral-muted hover:text-charcoal'
                    }`}
                  >
                    New Company / Role
                  </button>
                  <button
                    type="button"
                    onClick={() => setJobMode('saved')}
                    className={`py-1.5 text-xs font-semibold rounded-md transition-colors ${
                      jobMode === 'saved'
                        ? 'bg-white text-forest shadow-sm'
                        : 'text-neutral-muted hover:text-charcoal'
                    }`}
                  >
                    Saved Jobs ({jobs.length})
                  </button>
                </div>
              )}

              {jobMode === 'custom' || jobs.length === 0 ? (
                <div className="space-y-3">
                  <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
                    <Input
                      label="Target Company"
                      value={targetCompany}
                      onChange={(e) => setTargetCompany(e.target.value)}
                      placeholder="e.g. Deloitte, Google, Apollo Hospitals"
                    />
                    <Input
                      label="Target Profession / Role"
                      value={targetRole}
                      onChange={(e) => setTargetRole(e.target.value)}
                      placeholder="e.g. Tax Consultant, UX Designer, Doctor"
                      required
                    />
                  </div>

                  <Textarea
                    label="Job Description (Optional)"
                    rows={4}
                    value={targetJobDesc}
                    onChange={(e) => setTargetJobDesc(e.target.value)}
                    placeholder="Paste the exact job posting if you have it. If left blank, AI evaluates company-specific standards or common industry requirements for this role across peer companies."
                  />

                  <Input
                    label="Specific Requirements Override (Optional)"
                    value={optionalRequirements}
                    onChange={(e) => setOptionalRequirements(e.target.value)}
                    placeholder="Leave blank for automatic AI qualification lookup, or list comma-separated skills..."
                  />
                </div>
              ) : (
                <div className="space-y-3">
                  <div>
                    <label className="block text-xs font-semibold text-charcoal uppercase tracking-wider mb-1.5">
                      Select Saved Job Opportunity
                    </label>
                    <select
                      value={selectedJobId || ''}
                      onChange={(e) => setSelectedJobId(Number(e.target.value))}
                      className="w-full bg-ivory text-charcoal text-sm rounded-lg border border-neutral-border p-2.5 focus:outline-none focus:ring-2 focus:ring-forest/30 focus:border-forest"
                    >
                      {jobs.map((j) => (
                        <option key={j.id} value={j.id}>
                          {j.jobTitle} · {j.companyName}
                        </option>
                      ))}
                    </select>
                  </div>
                  {selectedJobId && (
                    <div className="p-3 bg-ivory rounded-lg text-xs text-neutral-muted leading-relaxed max-h-36 overflow-y-auto border border-neutral-border/70">
                      {jobs.find((j) => j.id === selectedJobId)?.descriptionText}
                    </div>
                  )}
                </div>
              )}

              {analysisError && (
                <div className="mt-4 p-3 rounded-lg bg-status-error-bg text-status-error border border-status-error/20 text-xs">
                  {analysisError}
                </div>
              )}

              <Button
                size="md"
                variant="primary"
                isLoading={isAnalyzing}
                onClick={handleRunAnalysis}
                className="w-full justify-center shadow-subtle mt-4"
                icon={<IconSparkles size={16} />}
              >
                Analyze Real Qualifications &amp; Match
              </Button>
            </Card>

            {/* Strict Evaluation Notice */}
            <div className="p-4 bg-ivory rounded-xl border border-neutral-border text-xs text-neutral-muted leading-relaxed">
              <strong className="text-charcoal block mb-1 flex items-center gap-1.5">
                <IconInfoCircle size={14} className="text-forest" />
                Strict Real-Data Evaluation Policy
              </strong>
              Only qualifications explicitly present in your attached PDF or manual resume are credited. If company-specific hiring criteria are unavailable without a pasted job description, the AI evaluates against common industry-standard requirements for that profession.
            </div>
          </div>

          {/* Right Column: Detailed Compatibility Results */}
          <div className="lg:col-span-7 space-y-6">
            {isLoading ? (
              <Card>
                <Skeleton className="h-6 w-48 mb-4" />
                <Skeleton className="h-20 w-full mb-4" />
                <Skeleton className="h-40 w-full" />
              </Card>
            ) : analysisResult ? (
              <>
                {/* Score Banner */}
                <Card variant="elevated" className="border-forest/30">
                  <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4 pb-5 border-b border-neutral-border">
                    <div>
                      <div className="flex flex-wrap items-center gap-2 mb-1">
                        <span className="text-xs font-semibold uppercase tracking-wider text-neutral-muted">
                          Strict Qualification Audit
                        </span>
                        {sourceInfo && (
                          <Badge variant={sourceInfo.variant} size="sm">
                            {sourceInfo.label}
                          </Badge>
                        )}
                      </div>
                      <h3 className="text-lg font-bold text-charcoal mt-0.5">
                        {analysisResult.jobTitle || 'Target Role'}
                      </h3>
                      <p className="text-xs text-neutral-muted">
                        Company: <strong className="text-charcoal">{analysisResult.companyName || 'Evaluated Company'}</strong>
                        {analysisResult.resumeTitle ? ` · Resume: ${analysisResult.resumeTitle}` : ''}
                      </p>
                    </div>

                    <div className="text-left sm:text-right">
                      <span className="text-xs uppercase font-medium text-neutral-muted block">
                        Compatibility Score
                      </span>
                      <div
                        className={`font-mono text-3xl font-extrabold ${
                          Number(analysisResult.compatibilityScore) >= 70
                            ? 'text-forest'
                            : Number(analysisResult.compatibilityScore) >= 40
                            ? 'text-saffron'
                            : 'text-status-error'
                        }`}
                      >
                        {analysisResult.compatibilityScore}%
                      </div>
                    </div>
                  </div>

                  {/* Qualification Verdict Summary */}
                  {analysisResult.qualificationSummary && (
                    <div className="mt-4 p-3.5 rounded-xl bg-ivory border border-neutral-border text-xs text-charcoal leading-relaxed">
                      <strong className="uppercase tracking-wider text-[11px] text-forest block mb-1">
                        Qualification Fit Verdict
                      </strong>
                      {analysisResult.qualificationSummary}
                    </div>
                  )}

                  {/* Required Qualifications Identified */}
                  {analysisResult.requiredQualifications && analysisResult.requiredQualifications.length > 0 && (
                    <div className="mt-4">
                      <span className="text-[11px] font-semibold uppercase tracking-wider text-neutral-muted block mb-2">
                        Required Qualifications &amp; Skills Evaluated ({analysisResult.requiredQualifications.length})
                      </span>
                      <div className="flex flex-wrap gap-1.5">
                        {analysisResult.requiredQualifications.map((req) => (
                          <span
                            key={req}
                            className="px-2 py-0.5 rounded text-xs bg-ivory text-charcoal border border-neutral-border"
                          >
                            {req}
                          </span>
                        ))}
                      </div>
                    </div>
                  )}

                  {/* Skills Grid: Matching vs Missing */}
                  <div className="grid grid-cols-1 md:grid-cols-2 gap-4 mt-5">
                    {/* Matching skills */}
                    <div className="p-4 rounded-xl bg-forest-surface/60 border border-forest/20">
                      <div className="flex items-center gap-1.5 text-xs font-semibold text-forest uppercase tracking-wider mb-2.5">
                        <IconCheck size={14} />
                        <span>Verified Matches ({analysisResult.matchingSkills?.length || 0})</span>
                      </div>
                      <div className="flex flex-wrap gap-1.5">
                        {analysisResult.matchingSkills?.length ? (
                          analysisResult.matchingSkills.map((skill) => (
                            <span
                              key={skill}
                              className="px-2 py-0.5 rounded text-xs bg-white text-forest font-medium border border-forest/20 shadow-subtle"
                            >
                              ✓ {skill}
                            </span>
                          ))
                        ) : (
                          <span className="text-xs text-neutral-muted">No matching qualifications verified in this resume.</span>
                        )}
                      </div>
                    </div>

                    {/* Missing skills */}
                    <div className="p-4 rounded-xl bg-status-error-bg/60 border border-status-error/20">
                      <div className="flex items-center gap-1.5 text-xs font-semibold text-status-error uppercase tracking-wider mb-2.5">
                        <IconAlertCircle size={14} />
                        <span>Missing Qualifications ({analysisResult.missingSkills?.length || 0})</span>
                      </div>
                      <div className="flex flex-wrap gap-1.5">
                        {analysisResult.missingSkills?.length ? (
                          analysisResult.missingSkills.map((skill) => (
                            <span
                              key={skill}
                              className="px-2 py-0.5 rounded text-xs bg-white text-status-error font-medium border border-status-error/20 shadow-subtle"
                            >
                              ! {skill}
                            </span>
                          ))
                        ) : (
                          <span className="text-xs text-neutral-muted">All evaluated qualifications were matched!</span>
                        )}
                      </div>
                    </div>
                  </div>

                  {/* Recommendations */}
                  {analysisResult.recommendations && (
                    <div className="mt-5 p-4 rounded-xl bg-ivory border border-neutral-border text-xs leading-relaxed">
                      <strong className="text-charcoal block mb-1 uppercase font-semibold tracking-wider text-[11px]">
                        Actionable Resume &amp; Qualification Improvements
                      </strong>
                      <p className="text-neutral-muted whitespace-pre-line">
                        {analysisResult.recommendations}
                      </p>
                    </div>
                  )}
                </Card>

                {/* Groq AI Generated Cover Letter Draft */}
                {analysisResult.coverLetterDraft && (
                  <Card>
                    <CardHeader
                      title="Role-Tailored Cover Letter Draft"
                      subtitle="Synthesized strictly from verified experience in your submitted resume"
                      action={
                        <Button
                          size="sm"
                          variant="secondary"
                          onClick={handleCopyCoverLetter}
                          icon={<IconCopy size={14} />}
                        >
                          {copiedCoverLetter ? 'Copied!' : 'Copy Draft'}
                        </Button>
                      }
                    />
                    <div className="p-4 rounded-xl bg-ivory border border-neutral-border text-xs text-charcoal leading-relaxed whitespace-pre-wrap font-sans">
                      {analysisResult.coverLetterDraft}
                    </div>
                  </Card>
                )}
              </>
            ) : (
              <Card className="text-center py-12">
                <IconFileText size={36} className="text-neutral-muted mx-auto mb-3" />
                <h3 className="text-sm font-semibold text-charcoal">No Resume Analysis Generated Yet</h3>
                <p className="text-xs text-neutral-muted mt-1 max-w-sm mx-auto">
                  Attach your real PDF resume or fill in the Manual Builder on the left, specify any target company and profession, and run strict AI evaluation.
                </p>
              </Card>
            )}
          </div>
        </div>
      )}

      {/* VIEW 2: APPLICATION TRACKER */}
      {activeTab === 'applications' && (
        <Card>
          <CardHeader
            title="Job Application Pipeline"
            subtitle="Track live interview statuses across your target opportunities"
          />
          <div className="overflow-x-auto">
            <table className="w-full text-left text-xs">
              <thead className="bg-ivory border-b border-neutral-border text-neutral-muted uppercase tracking-wider text-[11px]">
                <tr>
                  <th className="py-3 px-4 font-semibold">Position</th>
                  <th className="py-3 px-4 font-semibold">Company</th>
                  <th className="py-3 px-4 font-semibold">Current Status</th>
                  <th className="py-3 px-4 font-semibold">Update Status</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-neutral-border/60">
                {applications.map((app) => (
                  <tr key={app.id} className="hover:bg-ivory/50 transition-colors">
                    <td className="py-3.5 px-4 font-semibold text-charcoal">
                      {app.jobTitle}
                    </td>
                    <td className="py-3.5 px-4 text-neutral-muted">
                      {app.companyName}
                    </td>
                    <td className="py-3.5 px-4">
                      <Badge
                        variant={
                          app.status === 'OFFERED'
                            ? 'success'
                            : app.status === 'INTERVIEWING'
                            ? 'forest'
                            : app.status === 'REJECTED'
                            ? 'error'
                            : 'neutral'
                        }
                      >
                        {app.status}
                      </Badge>
                    </td>
                    <td className="py-3.5 px-4">
                      <select
                        value={app.status}
                        onChange={(e) => handleStatusUpdate(app.id, e.target.value as ApplicationStatus)}
                        className="bg-white text-xs text-charcoal rounded border border-neutral-border px-2 py-1 focus:outline-none focus:ring-1 focus:ring-forest"
                      >
                        <option value="SAVED">SAVED</option>
                        <option value="APPLIED">APPLIED</option>
                        <option value="ASSESSMENT">ASSESSMENT</option>
                        <option value="INTERVIEWING">INTERVIEWING</option>
                        <option value="OFFERED">OFFERED</option>
                        <option value="REJECTED">REJECTED</option>
                      </select>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </Card>
      )}

      {/* VIEW 3: ANALYSIS HISTORY */}
      {activeTab === 'history' && (
        <Card>
          <CardHeader
            title="Analysis History Log"
            subtitle="Previous strict qualification evaluations stored in MySQL"
          />
          <div className="space-y-3">
            {history.map((item) => (
              <div
                key={item.id}
                className="p-4 rounded-xl bg-ivory border border-neutral-border flex flex-col sm:flex-row sm:items-center justify-between gap-3 hover:bg-ivory-warm transition-colors"
              >
                <div>
                  <h4 className="text-sm font-semibold text-charcoal">
                    {item.jobTitle || 'Target Role'} · {item.companyName || 'Company'}
                  </h4>
                  <div className="flex items-center gap-2 mt-1 text-xs text-neutral-muted">
                    <span>Matches: {item.matchingSkills?.length || 0}</span>
                    <span>·</span>
                    <span>Gaps: {item.missingSkills?.length || 0}</span>
                    <span>·</span>
                    <span>{new Date(item.createdAt).toLocaleDateString()}</span>
                  </div>
                </div>

                <div className="flex items-center gap-3">
                  <div className="font-mono text-xl font-bold text-forest">
                    {item.compatibilityScore}%
                  </div>
                  <Button
                    size="sm"
                    variant="outline"
                    onClick={() => {
                      setAnalysisResult(item);
                      setActiveTab('analyzer');
                    }}
                  >
                    View Details
                  </Button>
                </div>
              </div>
            ))}
          </div>
        </Card>
      )}
    </div>
  );
};
