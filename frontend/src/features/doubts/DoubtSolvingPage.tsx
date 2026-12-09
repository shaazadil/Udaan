import React, { useState, useEffect, useRef } from 'react';
import { apiClient } from '../../services/apiClient';
import {
  IconSparkles,
  IconSend,
  IconPlus,
  IconTrash,
} from '../../components/brand/Icons';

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

const SECTION_HEADINGS = new Set([
  'core concept',
  'step-by-step breakdown',
  'step-by-step explanation',
  'practical example',
  'how this applies to your role',
  'key takeaway',
  'key takeaway for your target role',
  'how to approach this',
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
    <div className="space-y-4 text-[14.5px] text-charcoal leading-7">
      {blocks.map((block, bIdx) => {
        const lines = block.split('\n').map((l) => l.trim()).filter(Boolean);
        if (lines.length === 0) return null;

        const firstLineLower = lines[0].replace(/[:\-]+$/, '').trim().toLowerCase();
        const isHeadingBlock =
          SECTION_HEADINGS.has(firstLineLower) ||
          (lines.length > 1 &&
            lines[0].length < 48 &&
            !lines[0].endsWith('.') &&
            !/^\d+\.|^[•\-*]/.test(lines[0]));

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
                        ? 'pl-3.5 border-l-2 border-forest/25 text-charcoal leading-7'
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
  const [optimisticUserMsg, setOptimisticUserMsg] = useState<string | null>(null);
  const [questionInput, setQuestionInput] = useState('');
  const [targetRole, setTargetRole] = useState(() => localStorage.getItem('udaan_target_role') || '');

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
      localStorage.setItem(getActiveStorageKey(uid), String(full.id));
    } catch (err) {
      console.error('Failed to load doubt thread:', err);
    }
  };

  const loadDoubtsWorkspace = async (uid: number) => {
    setIsLoading(true);
    setErrorMsg(null);
    try {
      const sessionsList = await apiClient.get<DoubtSessionDto[]>(`/doubts?userId=${uid}`);
      setSessions(sessionsList);

      const rememberedId = Number(localStorage.getItem(getActiveStorageKey(uid)) || '0');
      const targetToLoad =
        sessionsList.find((s) => s.id === rememberedId)?.id || sessionsList[0]?.id;

      if (targetToLoad) {
        await loadThreadDetails(targetToLoad, uid);
      } else {
        setActiveSession(null);
      }
    } catch (err: any) {
      setErrorMsg(err.message || 'Unable to load saved chats.');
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
      setActiveSession(null);
      loadDoubtsWorkspace(newUid);
    };
    window.addEventListener('udaan_user_changed', handleUserChanged);
    return () => window.removeEventListener('udaan_user_changed', handleUserChanged);
  }, []);

  useEffect(() => {
    chatEndRef.current?.scrollIntoView({ behavior: 'smooth' });
  }, [activeSession?.messages?.length, optimisticUserMsg, isSending]);

  const handleStartNewChat = () => {
    setActiveSession(null);
    setQuestionInput('');
    setOptimisticUserMsg(null);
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
      setErrorMsg(err.message || 'Failed to delete chat.');
    }
  };

  const handleSendDoubt = async (overrideQuestion?: string) => {
    const cleanQ = (overrideQuestion ?? questionInput).trim();
    if (!cleanQ || isSending) return;

    setErrorMsg(null);
    setOptimisticUserMsg(cleanQ);
    if (!overrideQuestion) setQuestionInput('');
    setIsSending(true);

    try {
      const res = await apiClient.post<DoubtReplyResponse>(`/doubts/ask?userId=${activeUserId}`, {
        sessionId: activeSession?.id || null,
        question: cleanQ,
      });

      setOptimisticUserMsg(null);
      setActiveSession(res.session);
      localStorage.setItem(getActiveStorageKey(activeUserId), String(res.session.id));

      const updatedSessions = await apiClient.get<DoubtSessionDto[]>(`/doubts?userId=${activeUserId}`);
      setSessions(updatedSessions);
    } catch (err: any) {
      setOptimisticUserMsg(null);
      setQuestionInput(cleanQ);
      setErrorMsg(err.message || 'Failed to get response. Please try again.');
    } finally {
      setIsSending(false);
    }
  };

  const messages = activeSession?.messages || [];

  return (
    <div className="h-[calc(100vh-8.25rem)] min-h-[540px] flex flex-col md:flex-row rounded-2xl border border-neutral-border bg-white overflow-hidden shadow-subtle font-sans">
      {/* Left Sidebar Rail: Saved Chat History */}
      <aside className="w-full md:w-72 flex-shrink-0 border-b md:border-b-0 md:border-r border-neutral-border bg-ivory/70 flex flex-col max-h-48 md:max-h-none">
        <div className="p-3.5 border-b border-neutral-border">
          <button
            type="button"
            onClick={handleStartNewChat}
            className="w-full flex items-center justify-center gap-2 py-2.5 px-3 rounded-xl bg-forest text-white text-xs font-semibold hover:bg-forest-dark transition-colors shadow-subtle"
          >
            <IconPlus size={15} />
            <span>New Doubt Chat</span>
          </button>
        </div>

        <div className="flex-1 overflow-y-auto p-2.5 space-y-1">
          <div className="px-2 py-1 text-[10px] font-semibold uppercase tracking-wider text-neutral-muted">
            Saved Conversations ({sessions.length})
          </div>

          {isLoading && (
            <p className="px-2 py-3 text-xs text-neutral-muted">Loading history...</p>
          )}

          {!isLoading && sessions.length === 0 && (
            <p className="px-2 py-3 text-xs text-neutral-muted leading-relaxed">
              Your doubt-solving conversations are saved here automatically.
            </p>
          )}

          {sessions.map((s) => {
            const isSelected = activeSession?.id === s.id;
            return (
              <div
                key={s.id}
                onClick={() => loadThreadDetails(s.id, activeUserId)}
                className={`group flex items-center justify-between gap-2 px-3 py-2.5 rounded-xl cursor-pointer transition-colors ${
                  isSelected
                    ? 'bg-white border border-forest/30 text-charcoal shadow-subtle'
                    : 'text-neutral-muted hover:bg-white/70 hover:text-charcoal border border-transparent'
                }`}
              >
                <div className="min-w-0 flex-1">
                  <p className="text-xs font-medium truncate text-charcoal">{s.title}</p>
                  <p className="text-[10px] text-neutral-muted mt-0.5 truncate">
                    {s.messageCount} messages
                  </p>
                </div>
                <button
                  type="button"
                  onClick={(e) => handleDeleteThread(s.id, e)}
                  className="opacity-0 group-hover:opacity-100 text-neutral-muted hover:text-status-error p-1 transition-opacity flex-shrink-0"
                  title="Delete chat"
                >
                  <IconTrash size={13} />
                </button>
              </div>
            );
          })}
        </div>
      </aside>

      {/* Main Chatbot Panel */}
      <section className="flex-1 flex flex-col bg-white min-w-0">
        {/* Minimal Top Header */}
        <header className="px-5 py-3.5 border-b border-neutral-border flex items-center justify-between gap-3 bg-white">
          <div className="flex items-center gap-2.5 min-w-0">
            <div className="w-8 h-8 rounded-xl bg-forest-surface text-forest flex items-center justify-center flex-shrink-0">
              <IconSparkles size={16} />
            </div>
            <div className="min-w-0">
              <h1 className="text-sm font-semibold text-charcoal truncate">
                {activeSession ? activeSession.title : 'AI Powered Doubt Solving'}
              </h1>
              <p className="text-[11px] text-neutral-muted truncate">
                Automatically tailored to your resume &amp; target job
                {targetRole ? ` (${targetRole})` : ''}
              </p>
            </div>
          </div>
        </header>

        {/* Scrollable Chat Messages Area */}
        <div className="flex-1 overflow-y-auto px-4 md:px-8 py-6">
          {messages.length === 0 && !optimisticUserMsg ? (
            <div className="h-full max-w-2xl mx-auto flex flex-col items-center justify-center text-center px-4">
              <div className="w-12 h-12 rounded-2xl bg-forest-surface text-forest flex items-center justify-center mb-4">
                <IconSparkles size={24} />
              </div>
              <h2 className="text-xl font-serif font-bold text-charcoal">
                Ask any doubt for your target job
              </h2>
              <p className="text-sm text-neutral-muted mt-2 max-w-md leading-relaxed">
                I automatically understand your uploaded resume, target role, and required skills—just ask naturally and your chat stays saved across refreshes.
              </p>

              <div className="grid grid-cols-1 sm:grid-cols-3 gap-2.5 mt-6 w-full text-left">
                {[
                  'Explain the most important skill gap from my resume for this job',
                  'Walk me through a tricky real-world concept needed for my target role',
                  'Give me a step-by-step example I can discuss in interviews',
                ].map((prompt) => (
                  <button
                    key={prompt}
                    type="button"
                    onClick={() => handleSendDoubt(prompt)}
                    className="p-3 rounded-xl border border-neutral-border bg-ivory/60 hover:bg-ivory hover:border-forest/40 text-xs text-charcoal leading-relaxed transition-colors text-left"
                  >
                    {prompt}
                  </button>
                ))}
              </div>
            </div>
          ) : (
            <div className="max-w-3xl mx-auto space-y-6">
              {messages.map((msg) =>
                msg.senderRole === 'USER' ? (
                  <div key={msg.id} className="flex justify-end">
                    <div className="max-w-[80%] bg-forest text-white rounded-2xl rounded-br-sm px-4 py-3 text-[14.5px] leading-relaxed whitespace-pre-wrap shadow-subtle">
                      {msg.content}
                    </div>
                  </div>
                ) : (
                  <div key={msg.id} className="flex items-start gap-3.5">
                    <div className="w-8 h-8 rounded-full bg-saffron text-white flex items-center justify-center text-xs font-bold flex-shrink-0 mt-0.5">
                      AI
                    </div>
                    <div className="flex-1 min-w-0 pt-0.5">
                      <FormattedMentorMessage content={msg.content} />
                    </div>
                  </div>
                )
              )}

              {optimisticUserMsg && (
                <div className="flex justify-end">
                  <div className="max-w-[80%] bg-forest text-white rounded-2xl rounded-br-sm px-4 py-3 text-[14.5px] leading-relaxed whitespace-pre-wrap shadow-subtle">
                    {optimisticUserMsg}
                  </div>
                </div>
              )}

              {isSending && (
                <div className="flex items-start gap-3.5">
                  <div className="w-8 h-8 rounded-full bg-saffron text-white flex items-center justify-center text-xs font-bold flex-shrink-0">
                    AI
                  </div>
                  <div className="bg-ivory border border-neutral-border rounded-2xl px-4 py-3 text-xs text-neutral-muted italic">
                    Thinking...
                  </div>
                </div>
              )}

              <div ref={chatEndRef} />
            </div>
          )}
        </div>

        {/* Clean Bottom Chat Composer */}
        <div className="p-4 border-t border-neutral-border bg-white">
          <div className="max-w-3xl mx-auto space-y-2">
            {errorMsg && (
              <div className="px-3 py-2 rounded-lg bg-status-error-bg text-status-error text-xs">
                {errorMsg}
              </div>
            )}

            <div className="flex items-end gap-2 rounded-2xl border border-neutral-border bg-ivory/60 px-3.5 py-2.5 focus-within:border-forest focus-within:bg-white focus-within:ring-2 focus-within:ring-forest/15 transition-all">
              <textarea
                rows={1}
                value={questionInput}
                onChange={(e) => setQuestionInput(e.target.value)}
                onKeyDown={(e) => {
                  if (e.key === 'Enter' && !e.shiftKey) {
                    e.preventDefault();
                    handleSendDoubt();
                  }
                }}
                placeholder="Ask any doubt about the skills or concepts needed for your job..."
                className="flex-1 bg-transparent text-sm text-charcoal placeholder:text-neutral-muted focus:outline-none resize-none max-h-36 py-1 leading-relaxed"
              />
              <button
                type="button"
                disabled={!questionInput.trim() || isSending}
                onClick={() => handleSendDoubt()}
                className="w-9 h-9 rounded-xl bg-forest text-white flex items-center justify-center hover:bg-forest-dark disabled:opacity-40 disabled:cursor-not-allowed transition-colors flex-shrink-0"
                title="Send message"
              >
                <IconSend size={15} />
              </button>
            </div>
            <p className="text-[11px] text-center text-neutral-muted">
              Press Enter to send · Shift+Enter for new line · Chats are saved automatically
            </p>
          </div>
        </div>
      </section>
    </div>
  );
};
