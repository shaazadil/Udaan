import React, { useState, useEffect, useRef } from 'react';
import { apiClient } from '../../services/apiClient';
import type {
  InterviewCategory,
  InterviewDifficulty,
  AnswerEvaluation,
} from '../../types';
import {
  IconInterviews,
  IconCheck,
  IconAlertCircle,
  IconSparkles,
  IconArrowRight,
  IconRefresh,
  IconSend,
} from '../../components/brand/Icons';
import { Card, CardHeader } from '../../components/ui/Card';
import { Button } from '../../components/ui/Button';
import { Badge } from '../../components/ui/Badge';
import { Textarea } from '../../components/ui/Input';

interface SessionResponse {
  id: number;
  category: InterviewCategory;
  difficulty: InterviewDifficulty;
  status: string;
  overallScore?: number;
  summaryFeedback?: string;
  createdAt: string;
  questions: {
    id: number;
    questionText: string;
    questionType: string;
    skillName?: string;
    sequenceOrder: number;
    userAnswer?: string;
    evaluation?: AnswerEvaluation;
  }[];
}

interface ChatMessage {
  role: 'interviewer' | 'candidate';
  content: string;
  decisionalFocus?: string;
}

interface ChatTurnResponse {
  questionId: number;
  interviewerMessage: string;
  decisionalFocus?: string;
  questionCompleted: boolean;
  evaluation?: AnswerEvaluation;
}

export const InterviewPage: React.FC = () => {
  const [sessions, setSessions] = useState<SessionResponse[]>([]);
  const [activeSession, setActiveSession] = useState<SessionResponse | null>(null);
  const [currentQuestionIndex, setCurrentQuestionIndex] = useState(0);
  const [userAnswer, setUserAnswer] = useState('');
  const [latestEvaluation, setLatestEvaluation] = useState<AnswerEvaluation | null>(null);

  const [interviewMode, setInterviewMode] = useState<'chat' | 'standard'>('chat');
  const [chatHistoryMap, setChatHistoryMap] = useState<Record<number, ChatMessage[]>>({});
  const [chatInput, setChatInput] = useState('');
  const [isSendingChat, setIsSendingChat] = useState(false);
  const chatEndRef = useRef<HTMLDivElement | null>(null);

  const [isLoading, setIsLoading] = useState(true);
  const [isStarting, setIsStarting] = useState(false);
  const [isSubmitting, setIsSubmitting] = useState(false);

  // Setup form states
  const [category, setCategory] = useState<InterviewCategory>('TECHNICAL');
  const [difficulty, setDifficulty] = useState<InterviewDifficulty>('INTERMEDIATE');
  const [targetRole, setTargetRole] = useState(() => localStorage.getItem('udaan_target_role') || '');
  const [topic, setTopic] = useState('');
  const [questionCount, setQuestionCount] = useState<number>(3);

  const [activeUserId, setActiveUserId] = useState<number>(() => Number(localStorage.getItem('udaan_user_id') || '1'));

  const fetchSessions = async (uid: number) => {
    setIsLoading(true);
    try {
      const data = await apiClient.get<SessionResponse[]>(`/interviews?userId=${uid}`);
      setSessions(data);
      if (data.length > 0) {
        const latest = await apiClient.get<SessionResponse>(`/interviews/${data[0].id}`);
        setActiveSession(latest);
      } else {
        setActiveSession(null);
      }
    } catch (err) {
      console.error('Failed to load sessions:', err);
    } finally {
      setIsLoading(false);
    }
  };

  useEffect(() => {
    fetchSessions(activeUserId);
    const handleUserChanged = () => {
      const newUid = Number(localStorage.getItem('udaan_user_id') || '1');
      setActiveUserId(newUid);
      setTargetRole(localStorage.getItem('udaan_target_role') || '');
      setChatHistoryMap({});
      fetchSessions(newUid);
    };
    window.addEventListener('udaan_user_changed', handleUserChanged);
    return () => window.removeEventListener('udaan_user_changed', handleUserChanged);
  }, []);

  const currentQuestion = activeSession?.questions?.[currentQuestionIndex];
  const currentChatMessages: ChatMessage[] = currentQuestion
    ? chatHistoryMap[currentQuestion.id] || []
    : [];

  useEffect(() => {
    if (interviewMode === 'chat') {
      chatEndRef.current?.scrollIntoView({ behavior: 'smooth' });
    }
  }, [currentChatMessages.length, latestEvaluation, currentQuestionIndex, interviewMode]);

  const handleStartSession = async () => {
    if (!targetRole.trim() && !topic.trim()) {
      alert('Please enter a Target Role / Profession or an Interview Topic to begin.');
      return;
    }
    const clampedCount = Math.max(1, Math.min(30, Number(questionCount) || 3));
    setIsStarting(true);
    try {
      const newSession = await apiClient.post<SessionResponse>(`/interviews?userId=${activeUserId}`, {
        category,
        difficulty,
        targetRole: targetRole.trim(),
        topic: topic.trim() || undefined,
        questionCount: clampedCount,
      });

      setActiveSession(newSession);
      setCurrentQuestionIndex(0);
      setUserAnswer('');
      setChatInput('');
      setChatHistoryMap({});
      setLatestEvaluation(null);

      const updatedList = await apiClient.get<SessionResponse[]>(`/interviews?userId=${activeUserId}`);
      setSessions(updatedList);
    } catch (err: any) {
      alert(`Could not start interview session: ${err.message || 'Server error'}`);
    } finally {
      setIsStarting(false);
    }
  };

  const handleSendChatTurn = async (concludeQuestion = false) => {
    if (!activeSession || !currentQuestion) return;
    const trimmed = chatInput.trim();
    if (!concludeQuestion && !trimmed) return;
    if (concludeQuestion && currentChatMessages.length === 0 && !trimmed) return;

    const existingHistory = [...currentChatMessages];
    const updatedMessages: ChatMessage[] = trimmed
      ? [...existingHistory, { role: 'candidate', content: trimmed }]
      : [...existingHistory];

    setChatHistoryMap((prev) => ({
      ...prev,
      [currentQuestion.id]: updatedMessages,
    }));
    setChatInput('');
    setIsSendingChat(true);

    try {
      const res = await apiClient.post<ChatTurnResponse>(`/interviews/${activeSession.id}/chat`, {
        questionId: currentQuestion.id,
        userMessage: trimmed,
        history: existingHistory.map((m) => ({ role: m.role, content: m.content })),
        concludeQuestion,
      });

      setChatHistoryMap((prev) => ({
        ...prev,
        [currentQuestion.id]: [
          ...(prev[currentQuestion.id] || updatedMessages),
          {
            role: 'interviewer',
            content: res.interviewerMessage,
            decisionalFocus: res.decisionalFocus,
          },
        ],
      }));

      if (res.questionCompleted && res.evaluation) {
        setLatestEvaluation(res.evaluation);
        const refreshed = await apiClient.get<SessionResponse>(`/interviews/${activeSession.id}`);
        setActiveSession(refreshed);
      }
    } catch (err: any) {
      alert(`Chat turn failed: ${err.message || 'Server error'}`);
      setChatInput(trimmed);
    } finally {
      setIsSendingChat(false);
    }
  };

  const handleSubmitAnswer = async () => {
    if (!activeSession || !currentQuestion || !userAnswer.trim()) return;

    setIsSubmitting(true);
    try {
      const evalResult = await apiClient.post<AnswerEvaluation>(
        `/interviews/${activeSession.id}/answers`,
        {
          questionId: currentQuestion.id,
          userAnswer: userAnswer.trim(),
        }
      );
      setLatestEvaluation(evalResult);

      const refreshed = await apiClient.get<SessionResponse>(`/interviews/${activeSession.id}`);
      setActiveSession(refreshed);
    } catch (err: any) {
      alert(`Answer evaluation failed: ${err.message || 'Server error'}. Your typed answer has been preserved.`);
    } finally {
      setIsSubmitting(false);
    }
  };

  const handleNextQuestion = () => {
    if (!activeSession) return;
    if (currentQuestionIndex < activeSession.questions.length - 1) {
      const nextIdx = currentQuestionIndex + 1;
      setCurrentQuestionIndex(nextIdx);
      setUserAnswer(activeSession.questions[nextIdx].userAnswer || '');
      setChatInput('');
      setLatestEvaluation(null);
    }
  };

  const handleCompleteInterview = async () => {
    if (!activeSession) return;
    try {
      const finished = await apiClient.post<SessionResponse>(`/interviews/${activeSession.id}/complete`);
      setActiveSession(finished);
      fetchSessions(activeUserId);
    } catch (err) {
      console.error('Failed to complete session:', err);
    }
  };

  const activeEval = latestEvaluation || currentQuestion?.evaluation || null;

  return (
    <div className="space-y-6 font-sans">
      {/* Header */}
      <div className="flex flex-col md:flex-row md:items-center justify-between gap-4 pb-4 border-b border-neutral-border">
        <div>
          <span className="text-xs uppercase font-semibold tracking-wider text-forest">
            Module 3: Interview Intelligence
          </span>
          <h1 className="text-2xl md:text-3xl font-serif font-bold text-charcoal mt-0.5">
            Adaptive Mock Interviews &amp; Decisional Coaching
          </h1>
          <p className="text-sm text-neutral-muted mt-1">
            Practice up to 30 calibrated questions per session with an adaptive AI interviewer that asks live follow-up questions to sharpen your decision-making.
          </p>
        </div>

        <div className="flex items-center gap-2">
          {/* Interview Mode Toggle */}
          <div className="flex items-center gap-1 p-1 bg-white border border-neutral-border rounded-lg">
            <button
              type="button"
              onClick={() => setInterviewMode('chat')}
              className={`px-3 py-1.5 text-xs font-semibold rounded-md transition-colors ${
                interviewMode === 'chat'
                  ? 'bg-forest text-white'
                  : 'text-neutral-muted hover:text-charcoal'
              }`}
            >
              AI Chatbot Mode
            </button>
            <button
              type="button"
              onClick={() => setInterviewMode('standard')}
              className={`px-3 py-1.5 text-xs font-semibold rounded-md transition-colors ${
                interviewMode === 'standard'
                  ? 'bg-forest text-white'
                  : 'text-neutral-muted hover:text-charcoal'
              }`}
            >
              Standard Q&amp;A
            </button>
          </div>

          <Button
            size="sm"
            variant="secondary"
            onClick={() => fetchSessions(activeUserId)}
            icon={<IconRefresh size={14} />}
          >
            Refresh
          </Button>
        </div>
      </div>

      <div className="grid grid-cols-1 lg:grid-cols-12 gap-6">
        {/* Left Column: Interview Console */}
        <div className="lg:col-span-8 space-y-6">
          {activeSession ? (
            <Card variant="elevated">
              {/* Question Header */}
              <div className="flex flex-wrap items-center justify-between gap-2 pb-4 border-b border-neutral-border">
                <div className="flex flex-wrap items-center gap-2">
                  <Badge variant="forest">
                    Question {currentQuestionIndex + 1} of {activeSession.questions.length}
                  </Badge>
                  <Badge variant="neutral">
                    {activeSession.category} · {activeSession.difficulty}
                  </Badge>
                  {currentQuestion?.skillName && currentQuestion.skillName !== 'General' && (
                    <Badge variant="saffron" size="sm">
                      Topic: {currentQuestion.skillName}
                    </Badge>
                  )}
                </div>
                {activeSession.status === 'COMPLETED' && (
                  <Badge variant="success">Completed · Score: {activeSession.overallScore}/100</Badge>
                )}
              </div>

              {/* Question Switcher Strip */}
              {activeSession.questions.length > 1 && (
                <div className="flex flex-wrap items-center gap-1.5 mt-3">
                  {activeSession.questions.map((q, idx) => {
                    const isAnswered = Boolean(q.evaluation);
                    const isCurrent = idx === currentQuestionIndex;
                    return (
                      <button
                        key={q.id}
                        type="button"
                        onClick={() => {
                          setCurrentQuestionIndex(idx);
                          setUserAnswer(q.userAnswer || '');
                          setChatInput('');
                          setLatestEvaluation(null);
                        }}
                        className={`px-2 py-1 rounded text-xs font-semibold border transition-colors ${
                          isCurrent
                            ? 'bg-forest text-white border-forest'
                            : isAnswered
                            ? 'bg-forest-surface text-forest border-forest/30'
                            : 'bg-ivory text-neutral-muted border-neutral-border hover:text-charcoal'
                        }`}
                      >
                        Q{idx + 1}{isAnswered ? ' ✓' : ''}
                      </button>
                    );
                  })}
                </div>
              )}

              {/* CHATBOT INTERVIEW INTERFACE */}
              {interviewMode === 'chat' ? (
                <div className="mt-4 space-y-4">
                  {/* Chat Transcript Feed */}
                  <div className="max-h-[420px] overflow-y-auto space-y-3 p-3.5 rounded-xl bg-ivory border border-neutral-border">
                    {/* Initial AI Interviewer Question Bubble */}
                    <div className="flex items-start gap-2.5">
                      <div className="w-8 h-8 rounded-full bg-forest text-white flex items-center justify-center text-xs font-bold flex-shrink-0">
                        AI
                      </div>
                      <div className="flex-1 bg-white border border-neutral-border rounded-xl rounded-tl-none p-3.5 shadow-subtle">
                        <div className="flex items-center gap-2 mb-1">
                          <span className="text-[11px] font-semibold uppercase tracking-wider text-forest">
                            Udaan Interviewer · Question {currentQuestionIndex + 1}
                          </span>
                        </div>
                        <p className="text-sm font-medium text-charcoal leading-relaxed">
                          {currentQuestion?.questionText}
                        </p>
                      </div>
                    </div>

                    {/* Stored transcript if already answered earlier */}
                    {currentChatMessages.length === 0 && currentQuestion?.userAnswer && (
                      <div className="flex items-start justify-end gap-2.5">
                        <div className="max-w-[85%] bg-forest text-white rounded-xl rounded-tr-none p-3.5 text-sm leading-relaxed whitespace-pre-line">
                          {currentQuestion.userAnswer}
                        </div>
                      </div>
                    )}

                    {/* Live Multi-Turn Conversation */}
                    {currentChatMessages.map((msg, idx) =>
                      msg.role === 'candidate' ? (
                        <div key={idx} className="flex items-start justify-end gap-2.5">
                          <div className="max-w-[85%] bg-forest text-white rounded-xl rounded-tr-none p-3.5 text-sm leading-relaxed whitespace-pre-line shadow-subtle">
                            {msg.content}
                          </div>
                        </div>
                      ) : (
                        <div key={idx} className="flex items-start gap-2.5">
                          <div className="w-8 h-8 rounded-full bg-saffron text-white flex items-center justify-center text-xs font-bold flex-shrink-0">
                            AI
                          </div>
                          <div className="flex-1 bg-white border border-saffron/40 rounded-xl rounded-tl-none p-3.5 shadow-subtle">
                            <div className="flex flex-wrap items-center gap-2 mb-1">
                              <span className="text-[11px] font-semibold uppercase tracking-wider text-saffron">
                                Adaptive Follow-Up Probe
                              </span>
                              {msg.decisionalFocus && (
                                <Badge variant="saffron" size="sm">
                                  {msg.decisionalFocus}
                                </Badge>
                              )}
                            </div>
                            <p className="text-sm text-charcoal leading-relaxed whitespace-pre-line">
                              {msg.content}
                            </p>
                          </div>
                        </div>
                      )
                    )}

                    {isSendingChat && (
                      <div className="flex items-start gap-2.5">
                        <div className="w-8 h-8 rounded-full bg-forest text-white flex items-center justify-center text-xs font-bold flex-shrink-0">
                          AI
                        </div>
                        <div className="bg-white border border-neutral-border rounded-xl rounded-tl-none px-4 py-2.5 text-xs text-neutral-muted italic">
                          Analyzing your reasoning and preparing an adaptive follow-up...
                        </div>
                      </div>
                    )}

                    <div ref={chatEndRef} />
                  </div>

                  {/* Chat Composer (when question not yet evaluated) */}
                  {!activeEval && (
                    <div className="space-y-2.5">
                      <Textarea
                        label={
                          currentChatMessages.length === 0
                            ? 'Your Initial Answer'
                            : 'Reply to the AI Interviewer Follow-Up'
                        }
                        placeholder={
                          currentChatMessages.length === 0
                            ? 'Explain your decision, approach, and reasoning...'
                            : 'Defend your trade-off, address the edge case, and explain your decision logic...'
                        }
                        rows={4}
                        value={chatInput}
                        onChange={(e) => setChatInput(e.target.value)}
                        onKeyDown={(e) => {
                          if (e.key === 'Enter' && !e.shiftKey) {
                            e.preventDefault();
                            handleSendChatTurn(false);
                          }
                        }}
                        helperText="Press Enter to send (Shift+Enter for new line). The AI probes your decision-making with adaptive follow-up questions before grading."
                      />
                      <div className="flex flex-wrap items-center justify-between gap-2">
                        <span className="text-xs text-neutral-muted">
                          {currentChatMessages.length === 0
                            ? 'Step 1: Answer the prompt to receive an adaptive follow-up probe'
                            : 'Step 2: Reply to the follow-up probe or score this question now'}
                        </span>
                        <div className="flex items-center gap-2">
                          {currentChatMessages.some((m) => m.role === 'candidate') && (
                            <Button
                              size="sm"
                              variant="outline"
                              disabled={isSendingChat}
                              onClick={() => handleSendChatTurn(true)}
                            >
                              Evaluate &amp; Score Now
                            </Button>
                          )}
                          <Button
                            size="md"
                            variant="primary"
                            isLoading={isSendingChat}
                            disabled={!chatInput.trim()}
                            onClick={() => handleSendChatTurn(false)}
                            icon={<IconSend size={15} />}
                          >
                            {currentChatMessages.length === 0 ? 'Send Answer' : 'Send & Evaluate'}
                          </Button>
                        </div>
                      </div>
                    </div>
                  )}
                </div>
              ) : (
                /* STANDARD Q&A INTERFACE */
                <>
                  <div className="my-4 p-4 rounded-xl bg-ivory border border-neutral-border">
                    <span className="text-xs font-semibold uppercase tracking-wider text-neutral-muted block mb-1">
                      Interview Prompt / Scenario:
                    </span>
                    <p className="text-base font-medium text-charcoal leading-relaxed">
                      {currentQuestion?.questionText}
                    </p>
                  </div>

                  {!activeEval && (
                    <div className="space-y-4">
                      <Textarea
                        label="Your Interview Response"
                        placeholder="Structure your answer clearly. Explain your reasoning, practical steps, assumptions, and trade-offs..."
                        rows={7}
                        value={userAnswer}
                        onChange={(e) => setUserAnswer(e.target.value)}
                        helperText="Take your time to articulate concrete details. The evaluator weights domain accuracy and structured reasoning."
                      />

                      <div className="flex items-center justify-between pt-2">
                        <span className="text-xs text-neutral-muted">
                          Evaluated against real candidate rubric criteria
                        </span>
                        <Button
                          size="md"
                          variant="primary"
                          isLoading={isSubmitting}
                          disabled={!userAnswer.trim()}
                          onClick={handleSubmitAnswer}
                          icon={<IconSend size={15} />}
                        >
                          Submit for Evaluation
                        </Button>
                      </div>
                    </div>
                  )}
                </>
              )}

              {/* EVALUATION CARD (SHARED ACROSS BOTH MODES ONCE GRADED) */}
              {activeEval && (
                <div className="space-y-4 pt-4 mt-4 border-t border-neutral-border">
                  <div className="p-4 rounded-xl bg-forest-surface border border-forest/30 flex items-center justify-between">
                    <div>
                      <span className="text-xs font-semibold uppercase tracking-wider text-forest">
                        Multi-Dimensional &amp; Decisional Score
                      </span>
                      <div className="text-xl font-bold text-charcoal mt-0.5">
                        Performance Assessment
                      </div>
                    </div>
                    <div className="text-right">
                      <span className="font-mono text-3xl font-extrabold text-forest">
                        {activeEval.score}
                      </span>
                      <span className="text-xs text-neutral-muted"> / 100</span>
                    </div>
                  </div>

                  <div className="grid grid-cols-1 sm:grid-cols-2 gap-4 text-xs">
                    <div className="p-4 rounded-xl bg-status-success-bg/70 border border-status-success/20">
                      <div className="flex items-center gap-1.5 font-semibold text-status-success mb-1">
                        <IconCheck size={14} />
                        <span>Observed Strengths</span>
                      </div>
                      <p className="text-neutral-muted leading-relaxed">
                        {activeEval.strengths}
                      </p>
                    </div>

                    <div className="p-4 rounded-xl bg-status-warning-bg/70 border border-status-warning/20">
                      <div className="flex items-center gap-1.5 font-semibold text-status-warning mb-1">
                        <IconAlertCircle size={14} />
                        <span>Decisional &amp; Improvement Tips</span>
                      </div>
                      <p className="text-neutral-muted leading-relaxed">
                        {activeEval.weaknesses || activeEval.improvementTips}
                      </p>
                    </div>
                  </div>

                  {activeEval.idealAnswer && (
                    <div className="p-4 rounded-xl bg-ivory border border-neutral-border text-xs">
                      <strong className="text-charcoal block mb-1 uppercase font-semibold tracking-wider text-[11px]">
                        Ideal Benchmark Response
                      </strong>
                      <p className="text-neutral-muted leading-relaxed whitespace-pre-line">
                        {activeEval.idealAnswer}
                      </p>
                    </div>
                  )}

                  <div className="flex items-center justify-end gap-3 pt-2">
                    {currentQuestionIndex < activeSession.questions.length - 1 ? (
                      <Button
                        size="md"
                        variant="primary"
                        onClick={handleNextQuestion}
                        icon={<IconArrowRight size={16} />}
                        iconPosition="right"
                      >
                        Next Question
                      </Button>
                    ) : (
                      <Button
                        size="md"
                        variant="saffron"
                        onClick={handleCompleteInterview}
                        icon={<IconCheck size={16} />}
                        iconPosition="right"
                      >
                        Finalize Mock Interview
                      </Button>
                    )}
                  </div>
                </div>
              )}
            </Card>
          ) : (
            <Card className="text-center py-16">
              <IconInterviews size={44} className="text-neutral-muted mx-auto mb-3" />
              <h3 className="text-base font-semibold text-charcoal">No Interview In Progress</h3>
              <p className="text-xs text-neutral-muted mt-1 max-w-sm mx-auto mb-6">
                Configure your role, topic, difficulty, and question count (up to 30) on the right, then launch an adaptive chatbot interview.
              </p>
            </Card>
          )}
        </div>

        {/* Right Column: Setup Panel & Session History */}
        <div className="lg:col-span-4 space-y-6">
          {/* New Session Configuration Card */}
          <Card>
            <CardHeader
              title="Launch Mock Interview"
              subtitle="Choose topic, difficulty, role & up to 30 questions"
            />

            <div className="space-y-4">
              <div>
                <label className="block text-xs font-semibold text-charcoal uppercase tracking-wider mb-1.5">
                  Target Profession / Role
                </label>
                <input
                  type="text"
                  value={targetRole}
                  onChange={(e) => setTargetRole(e.target.value)}
                  placeholder="e.g. Tax Consultant, UX Designer, Software Engineer"
                  className="w-full bg-ivory text-charcoal text-sm rounded-lg border border-neutral-border p-2.5 focus:outline-none focus:ring-2 focus:ring-forest"
                />
              </div>

              <div>
                <label className="block text-xs font-semibold text-charcoal uppercase tracking-wider mb-1.5">
                  Specific Topic / Focus Area (Optional)
                </label>
                <input
                  type="text"
                  value={topic}
                  onChange={(e) => setTopic(e.target.value)}
                  placeholder="e.g. GST Audits, Spring @Transactional, Patient Triage"
                  className="w-full bg-ivory text-charcoal text-sm rounded-lg border border-neutral-border p-2.5 focus:outline-none focus:ring-2 focus:ring-forest"
                />
                <p className="text-[11px] text-neutral-muted mt-1">
                  Leave blank for a full role assessment, or enter any topic to focus every question on it.
                </p>
              </div>

              <div>
                <label className="block text-xs font-semibold text-charcoal uppercase tracking-wider mb-1.5">
                  Number of Questions (1–30)
                </label>
                <div className="flex flex-wrap items-center gap-1.5">
                  {[3, 5, 10, 15, 20, 30].map((num) => (
                    <button
                      key={num}
                      type="button"
                      onClick={() => setQuestionCount(num)}
                      className={`px-2.5 py-1.5 text-xs font-semibold rounded-lg border transition-colors ${
                        questionCount === num
                          ? 'bg-forest text-white border-forest'
                          : 'bg-ivory text-charcoal border-neutral-border hover:bg-ivory-warm'
                      }`}
                    >
                      {num}
                    </button>
                  ))}
                  <input
                    type="number"
                    min={1}
                    max={30}
                    value={questionCount}
                    onChange={(e) => {
                      const val = parseInt(e.target.value, 10);
                      setQuestionCount(Number.isNaN(val) ? 1 : Math.max(1, Math.min(30, val)));
                    }}
                    className="w-16 bg-ivory text-charcoal text-sm font-mono font-semibold text-center rounded-lg border border-neutral-border p-1.5 focus:outline-none focus:ring-2 focus:ring-forest"
                    aria-label="Custom question count"
                  />
                </div>
              </div>

              <div>
                <label className="block text-xs font-semibold text-charcoal uppercase tracking-wider mb-1.5">
                  Interview Category
                </label>
                <select
                  value={category}
                  onChange={(e) => setCategory(e.target.value as InterviewCategory)}
                  className="w-full bg-ivory text-charcoal text-sm rounded-lg border border-neutral-border p-2.5 focus:outline-none focus:ring-2 focus:ring-forest"
                >
                  <option value="TECHNICAL">Domain / Technical Deep-Dive</option>
                  <option value="CONCEPTUAL">Conceptual &amp; Case Architecture</option>
                  <option value="BEHAVIORAL">Behavioural &amp; Situational</option>
                  <option value="MIXED">Mixed Calibration</option>
                </select>
              </div>

              <div>
                <label className="block text-xs font-semibold text-charcoal uppercase tracking-wider mb-1.5">
                  Target Difficulty
                </label>
                <select
                  value={difficulty}
                  onChange={(e) => setDifficulty(e.target.value as InterviewDifficulty)}
                  className="w-full bg-ivory text-charcoal text-sm rounded-lg border border-neutral-border p-2.5 focus:outline-none focus:ring-2 focus:ring-forest"
                >
                  <option value="BEGINNER">Junior / Entry Level</option>
                  <option value="INTERMEDIATE">Intermediate (2-4 YOE)</option>
                  <option value="ADVANCED">Senior / Staff (5+ YOE)</option>
                </select>
              </div>

              <Button
                size="md"
                variant="primary"
                isLoading={isStarting}
                onClick={handleStartSession}
                className="w-full justify-center mt-2 shadow-subtle"
                icon={<IconSparkles size={16} />}
              >
                Start {questionCount}-Question Interview
              </Button>
            </div>
          </Card>

          {/* Past Sessions Card */}
          <Card>
            <CardHeader
              title="Interview History"
              subtitle="Previous practice records in MySQL"
            />
            <div className="space-y-2.5">
              {isLoading && <div className="text-xs text-neutral-muted py-2">Loading sessions from MySQL...</div>}
              {sessions.map((s) => (
                <div
                  key={s.id}
                  onClick={async () => {
                    const full = await apiClient.get<SessionResponse>(`/interviews/${s.id}`);
                    setActiveSession(full);
                    setCurrentQuestionIndex(0);
                    setUserAnswer(full.questions?.[0]?.userAnswer || '');
                    setChatInput('');
                    setLatestEvaluation(null);
                  }}
                  className={`p-3 rounded-lg border cursor-pointer transition-colors ${
                    activeSession?.id === s.id
                      ? 'bg-forest-surface border-forest/40'
                      : 'bg-ivory border-neutral-border hover:bg-ivory-warm'
                  }`}
                >
                  <div className="flex items-center justify-between">
                    <span className="text-xs font-semibold text-charcoal">
                      Session #{s.id} · {s.category}
                    </span>
                    <Badge variant={s.status === 'COMPLETED' ? 'forest' : 'neutral'} size="sm">
                      {s.overallScore ? `${s.overallScore}/100` : s.status}
                    </Badge>
                  </div>
                  <div className="text-[11px] text-neutral-muted mt-1 flex items-center justify-between">
                    <span>Difficulty: {s.difficulty}</span>
                    <span>{new Date(s.createdAt).toLocaleDateString()}</span>
                  </div>
                </div>
              ))}
            </div>
          </Card>
        </div>
      </div>
    </div>
  );
};
