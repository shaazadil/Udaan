import React, { useState, useEffect, useRef } from 'react';
import { apiClient } from '../../services/apiClient';
import {
  IconSparkles,
  IconSend,
  IconPlus,
  IconTrash,
  IconRefresh,
  IconBookOpen,
} from '../../components/brand/Icons';
import { Card, CardHeader } from '../../components/ui/Card';
import { Button } from '../../components/ui/Button';
import { Badge } from '../../components/ui/Badge';
import { Input, Textarea } from '../../components/ui/Input';

interface DoubtMessageDto {
  id: number;
  senderRole: 'USER' | 'ASSISTANT';
  content: string;
  topic?: string;
  createdAt: string;
}

interface DoubtSessionDto {
  id: number;
  title: string;
  targetRole?: string;
  topic?: string;
  messageCount: number;
  createdAt: string;
  updatedAt: string;
  messages?: DoubtMessageDto[];
}

interface DoubtReplyResponse {
  session: DoubtSessionDto;
  userMessage: DoubtMessageDto;
  assistantMessage: DoubtMessageDto;
}

interface GapContext {
  targetRole?: string;
  missingSkills?: string[];
  criticalGaps?: string[];
  demonstratedSkills?: string[];
}

const SECTION_HEADINGS = new Set([
  'core concept',
  'step-by-step breakdown',
  'practical example',
  'key takeaway',
  'key takeaway for your target role',
  'how to approach this doubt',
  'summary',
  'common pitfalls',
]);

const FormattedMentorMessage: React.FC<{ content: string }> = ({ content }) => {
  const blocks = content
    .replace(/\r\n/g, '\n')
    .split(/\n{2,}/)
    .map((b) => b.trim())
    .filter(Boolean);

  return (
    <div className="space-y-4 text-[14px] text-charcoal leading-7">
      {blocks.map((block, bIdx) => {
        const lines = block.split('\n').map((l) => l.trim()).filter(Boolean);
        if (lines.length === 0) return null;

        const firstLineLower = lines[0].replace(/[:\-]+$/, '').trim().toLowerCase();
        const isHeadingBlock =
          SECTION_HEADINGS.has(firstLineLower) ||
          (lines.length > 1 && lines[0].length < 48 && !lines[0].endsWith('.') && !/^\d+\.|^[•\-*]/.test(lines[0]));

        const heading = isHeadingBlock ? lines[0].replace(/:$/, '') : null;
        const bodyLines = isHeadingBlock ? lines.slice(1) : lines;

        return (
          <div key={bIdx} className="space-y-2">
            {heading && (
              <h4 className="text-xs font-bold uppercase tracking-wider text-forest pt-1">
                {heading}
              </h4>
            )}
            <div className="space-y-2">
              {bodyLines.map((line, lIdx) => {
                const isList = /^\d+\.\s+/.test(line) || /^[•\-*]\s+/.test(line);
                return (
                  <p
                    key={lIdx}
                    className={
                      isList
                        ? 'pl-3 border-l-2 border-forest/25 text-charcoal leading-7'
                        : 'text-charcoal leading-7'
                    }
                  >
                    {line}
                  </p>
                );
              })}
            </div>
          </div>
        );
      })}
    </div>
  );
};

export const DoubtSolvingPage: React.FC = () => {
  const [sessions, setSessions] = useState<DoubtSessionDto[]>([]);
  const [activeSession, setActiveSession] = useState<DoubtSessionDto | null>(null);
  const [targetRole, setTargetRole] = useState(() => localStorage.getItem('udaan_target_role') || '');
  const [topic, setTopic] = useState('');
  const [questionInput, setQuestionInput] = useState('');
  const [suggestedSkills, setSuggestedSkills] = useState<string[]>([]);

  const [isLoading, setIsLoading] = useState(true);
  const [isSending, setIsSending] = useState(false);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);
  const chatEndRef = useRef<HTMLDivElement | null>(null);

  const [activeUserId, setActiveUserId] = useState<number>(() =>
    Number(localStorage.getItem('udaan_user_id') || '1')
  );

  const getActiveStorageKey = (uid: number) => `udaan_active_doubt_session_${uid}`;

  const loadThreadDetails = async (sessionId: number, uid: number) => {
    try {
      const full = await apiClient.get<DoubtSessionDto>(`/doubts/${sessionId}`);
      setActiveSession(full);
      if (full.targetRole) setTargetRole(full.targetRole);
      if (full.topic) setTopic(full.topic);
      localStorage.setItem(getActiveStorageKey(uid), String(full.id));
    } catch (err) {
      console.error('Failed to load doubt thread:', err);
    }
  };

  const loadDoubtsWorkspace = async (uid: number) => {
    setIsLoading(true);
    setErrorMsg(null);
    try {
      const [sessionsList, gapData] = await Promise.all([
        apiClient.get<DoubtSessionDto[]>(`/doubts?userId=${uid}`),
        apiClient.get<GapContext>(`/skills/gap-analysis?userId=${uid}`).catch(() => null),
      ]);

      setSessions(sessionsList);

      if (gapData) {
        if (gapData.targetRole) {
          setTargetRole((prev) => prev || gapData.targetRole || '');
        }
        const combined = [
          ...(gapData.criticalGaps || []),
          ...(gapData.missingSkills || []),
          ...(gapData.demonstratedSkills || []),
        ];
        const unique = Array.from(new Set(combined.filter(Boolean))).slice(0, 10);
        setSuggestedSkills(unique);
      }

      const rememberedId = Number(localStorage.getItem(getActiveStorageKey(uid)) || '0');
      const targetToLoad =
        sessionsList.find((s) => s.id === rememberedId)?.id || sessionsList[0]?.id;

      if (targetToLoad) {
        await loadThreadDetails(targetToLoad, uid);
      } else {
        setActiveSession(null);
      }
    } catch (err: any) {
      setErrorMsg(err.message || 'Unable to load saved doubt chats.');
    } finally {
      setIsLoading(false);
    }
  };

  useEffect(() => {
    loadDoubtsWorkspace(activeUserId);
    const handleUserChanged = () => {
      const newUid = Number(localStorage.getItem('udaan_user_id') || '1');
      setActiveUserId(newUid);
      setTargetRole(localStorage.getItem('udaan_target_role') || '');
      setTopic('');
      setActiveSession(null);
      loadDoubtsWorkspace(newUid);
    };
    window.addEventListener('udaan_user_changed', handleUserChanged);
    return () => window.removeEventListener('udaan_user_changed', handleUserChanged);
  }, []);

  useEffect(() => {
    chatEndRef.current?.scrollIntoView({ behavior: 'smooth' });
  }, [activeSession?.messages?.length, isSending]);

  const handleStartNewThread = () => {
    setActiveSession(null);
    setTopic('');
    setQuestionInput('');
    setErrorMsg(null);
    localStorage.removeItem(getActiveStorageKey(activeUserId));
  };

  const handleDeleteThread = async (sessionId: number, e: React.MouseEvent) => {
    e.stopPropagation();
    try {
      await apiClient.delete(`/doubts/${sessionId}`);
      const remaining = sessions.filter((s) => s.id !== sessionId);
      setSessions(remaining);
      if (activeSession?.id === sessionId) {
        localStorage.removeItem(getActiveStorageKey(activeUserId));
        if (remaining.length > 0) {
          await loadThreadDetails(remaining[0].id, activeUserId);
        } else {
          setActiveSession(null);
        }
      }
    } catch (err: any) {
      setErrorMsg(err.message || 'Failed to delete chat thread.');
    }
  };

  const handleSendDoubt = async () => {
    const cleanQ = questionInput.trim();
    if (!cleanQ || isSending) return;

    setErrorMsg(null);
    setIsSending(true);

    try {
      const res = await apiClient.post<DoubtReplyResponse>(`/doubts/ask?userId=${activeUserId}`, {
        sessionId: activeSession?.id || null,
        targetRole: targetRole.trim() || undefined,
        topic: topic.trim() || undefined,
        question: cleanQ,
      });

      setActiveSession(res.session);
      setQuestionInput('');
      localStorage.setItem(getActiveStorageKey(activeUserId), String(res.session.id));

      const updatedSessions = await apiClient.get<DoubtSessionDto[]>(`/doubts?userId=${activeUserId}`);
      setSessions(updatedSessions);
    } catch (err: any) {
      setErrorMsg(err.message || 'Failed to resolve doubt. Please try again.');
    } finally {
      setIsSending(false);
    }
  };

  const messages = activeSession?.messages || [];

  return (
    <div className="space-y-6 font-sans">
      {/* Page Header */}
      <div className="flex flex-col md:flex-row md:items-center justify-between gap-4 pb-4 border-b border-neutral-border">
        <div>
          <span className="text-xs uppercase font-semibold tracking-wider text-forest">
            AI Mentor &amp; Concept Clarity
          </span>
          <h1 className="text-2xl md:text-3xl font-serif font-bold text-charcoal mt-0.5">
            AI Powered Doubt Solving
          </h1>
          <p className="text-sm text-neutral-muted mt-1">
            Ask any conceptual or practical doubt about the skills required for your target job. All conversations are permanently saved in MySQL.
          </p>
        </div>

        <div className="flex items-center gap-2">
          <Button
            size="sm"
            variant="secondary"
            onClick={() => loadDoubtsWorkspace(activeUserId)}
            icon={<IconRefresh size={14} />}
          >
            Refresh
          </Button>
          <Button
            size="sm"
            variant="primary"
            onClick={handleStartNewThread}
            icon={<IconPlus size={14} />}
          >
            New Doubt Chat
          </Button>
        </div>
      </div>

      {errorMsg && (
        <div className="p-3.5 rounded-xl bg-status-error-bg text-status-error border border-status-error/20 text-xs">
          {errorMsg}
        </div>
      )}

      <div className="grid grid-cols-1 lg:grid-cols-12 gap-6">
        {/* Left Sidebar: Saved Chat History */}
        <div className="lg:col-span-4 space-y-4">
          <Card>
            <CardHeader
              title={`Saved Doubt Chats (${sessions.length})`}
              subtitle="Persisted automatically—safe across refresh"
              action={
                <Button size="sm" variant="outline" onClick={handleStartNewThread} icon={<IconPlus size={13} />}>
                  New
                </Button>
              }
            />

            <div className="space-y-2 max-h-[540px] overflow-y-auto pr-1">
              {isLoading && (
                <div className="text-xs text-neutral-muted py-4 text-center">
                  Loading saved conversations...
                </div>
              )}

              {!isLoading && sessions.length === 0 && (
                <div className="p-4 rounded-xl bg-ivory border border-neutral-border text-xs text-neutral-muted text-center leading-relaxed">
                  No saved doubt threads yet. Ask your first question on the right and it will be saved here permanently.
                </div>
              )}

              {sessions.map((s) => {
                const isSelected = activeSession?.id === s.id;
                return (
                  <div
                    key={s.id}
                    onClick={() => loadThreadDetails(s.id, activeUserId)}
                    className={`group p-3 rounded-xl border cursor-pointer transition-colors ${
                      isSelected
                        ? 'bg-forest-surface border-forest/40'
                        : 'bg-ivory border-neutral-border hover:bg-ivory-warm'
                    }`}
                  >
                    <div className="flex items-start justify-between gap-2">
                      <h4 className="text-xs font-semibold text-charcoal line-clamp-2 leading-relaxed">
                        {s.title}
                      </h4>
                      <button
                        type="button"
                        onClick={(e) => handleDeleteThread(s.id, e)}
                        className="text-neutral-muted hover:text-status-error opacity-70 group-hover:opacity-100 flex-shrink-0 p-0.5"
                        title="Delete conversation"
                      >
                        <IconTrash size={13} />
                      </button>
                    </div>
                    <div className="flex items-center justify-between gap-2 mt-2 text-[11px] text-neutral-muted">
                      <span className="truncate">{s.topic || s.targetRole || 'General'}</span>
                      <Badge variant={isSelected ? 'forest' : 'neutral'} size="sm">
                        {s.messageCount} msgs
                      </Badge>
                    </div>
                  </div>
                );
              })}
            </div>
          </Card>
        </div>

        {/* Right Main Column: Context Bar + Spaced Chat Area */}
        <div className="lg:col-span-8 space-y-4">
          <Card variant="elevated">
            {/* Subject / Skill Context Controls */}
            <div className="pb-4 border-b border-neutral-border space-y-3">
              <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
                <Input
                  label="Target Job / Profession"
                  value={targetRole}
                  onChange={(e) => setTargetRole(e.target.value)}
                  placeholder="e.g. Tax Consultant, UX Designer, Backend Engineer"
                />
                <Input
                  label="Doubt Topic / Required Skill"
                  value={topic}
                  onChange={(e) => setTopic(e.target.value)}
                  placeholder="e.g. GST Input Tax Credit, Spring @Transactional, DCF"
                />
              </div>

              {suggestedSkills.length > 0 && (
                <div>
                  <span className="text-[11px] font-semibold uppercase tracking-wider text-neutral-muted block mb-1.5">
                    Required Skills from Your Job Profile (click to set topic):
                  </span>
                  <div className="flex flex-wrap gap-1.5">
                    {suggestedSkills.map((sk) => (
                      <button
                        key={sk}
                        type="button"
                        onClick={() => setTopic(sk)}
                        className={`px-2.5 py-1 rounded-full text-xs font-medium border transition-colors ${
                          topic === sk
                            ? 'bg-forest text-white border-forest'
                            : 'bg-ivory text-charcoal border-neutral-border hover:border-forest/50'
                        }`}
                      >
                        {sk}
                      </button>
                    ))}
                  </div>
                </div>
              )}
            </div>

            {/* Spaced Conversation Feed */}
            <div className="my-4 h-[460px] overflow-y-auto px-2 py-3 space-y-6 bg-ivory/70 rounded-xl border border-neutral-border">
              {messages.length === 0 && !isSending ? (
                <div className="h-full flex flex-col items-center justify-center text-center px-6">
                  <div className="w-12 h-12 rounded-2xl bg-forest-surface text-forest flex items-center justify-center mb-3">
                    <IconBookOpen size={24} />
                  </div>
                  <h3 className="text-base font-semibold text-charcoal">
                    Ask Any Job-Skill Doubt
                  </h3>
                  <p className="text-xs text-neutral-muted mt-1.5 max-w-md leading-relaxed">
                    Choose a required skill chip above or type your own topic, then ask what confuses you. Explanations are cleanly formatted, well-spaced, and saved automatically to MySQL.
                  </p>
                </div>
              ) : (
                messages.map((msg) =>
                  msg.senderRole === 'USER' ? (
                    <div key={msg.id} className="flex justify-end px-2">
                      <div className="max-w-[82%] bg-forest text-white rounded-2xl rounded-tr-sm px-5 py-3.5 shadow-subtle space-y-1.5">
                        {msg.topic && (
                          <span className="text-[10px] uppercase tracking-wider text-white/75 font-semibold block">
                            Topic: {msg.topic}
                          </span>
                        )}
                        <p className="text-sm leading-7 whitespace-pre-wrap">{msg.content}</p>
                      </div>
                    </div>
                  ) : (
                    <div key={msg.id} className="flex items-start gap-3 px-2">
                      <div className="w-8 h-8 rounded-full bg-saffron text-white flex items-center justify-center text-xs font-bold flex-shrink-0 mt-1">
                        AI
                      </div>
                      <div className="flex-1 bg-white border border-neutral-border rounded-2xl rounded-tl-sm px-6 py-5 shadow-subtle">
                        <div className="flex items-center justify-between gap-2 pb-3 mb-3 border-b border-neutral-border/70">
                          <span className="text-xs font-bold uppercase tracking-wider text-forest flex items-center gap-1.5">
                            <IconSparkles size={13} />
                            AI Mentor Explanation
                          </span>
                          {msg.topic && (
                            <Badge variant="neutral" size="sm">
                              {msg.topic}
                            </Badge>
                          )}
                        </div>
                        <FormattedMentorMessage content={msg.content} />
                      </div>
                    </div>
                  )
                )
              )}

              {isSending && (
                <div className="flex items-start gap-3 px-2">
                  <div className="w-8 h-8 rounded-full bg-forest text-white flex items-center justify-center text-xs font-bold flex-shrink-0">
                    AI
                  </div>
                  <div className="bg-white border border-neutral-border rounded-2xl rounded-tl-sm px-5 py-4 text-xs text-neutral-muted italic shadow-subtle">
                    Preparing a clear, step-by-step explanation for your doubt...
                  </div>
                </div>
              )}

              <div ref={chatEndRef} />
            </div>

            {/* Bottom Doubt Input Composer */}
            <div className="space-y-3 pt-2 border-t border-neutral-border">
              <Textarea
                label="Ask Your Doubt"
                placeholder="Type what you want explained clearly (e.g. 'How does Input Tax Credit reversal work under Rule 42?' or 'Explain optimistic vs pessimistic locking with an example')..."
                rows={3}
                value={questionInput}
                onChange={(e) => setQuestionInput(e.target.value)}
                onKeyDown={(e) => {
                  if (e.key === 'Enter' && !e.shiftKey) {
                    e.preventDefault();
                    handleSendDoubt();
                  }
                }}
                helperText="Press Enter to send (Shift+Enter for new line). Your chat is automatically saved in the database."
              />

              <div className="flex items-center justify-between">
                <span className="text-xs text-neutral-muted">
                  {activeSession
                    ? `Continuing Thread #${activeSession.id}`
                    : 'Starting a new saved doubt thread'}
                </span>
                <Button
                  size="md"
                  variant="primary"
                  isLoading={isSending}
                  disabled={!questionInput.trim()}
                  onClick={handleSendDoubt}
                  icon={<IconSend size={15} />}
                >
                  Solve My Doubt
                </Button>
              </div>
            </div>
          </Card>
        </div>
      </div>
    </div>
  );
};
