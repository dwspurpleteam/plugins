import type { PluginSdk, SecureLaunchParams, SecureLaunchContext } from '@dwspurpleteam/plugin-frontend-sdk';

export class ApiFailure extends Error {
  readonly status: number;
  readonly code: string;
  readonly fieldErrors: readonly { path: string }[];
  constructor(status: number, code: string, fields?: unknown) {
    super(code);
    this.status = status;
    this.code = code;
    this.fieldErrors = Array.isArray(fields)
      ? fields
        .slice(0, 20)
        .flatMap(field =>
          field && typeof field.path === 'string' && /^[a-zA-Z0-9_.\[\]]{1,100}$/.test(field.path)
            ? [{ path: field.path }]
            : []
        )
      : [];
  }
}
export class ResponseScope {
  private epoch = 0;
  invalidate(): void {
    this.epoch++;
  }
  async run<T>(work: () => Promise<T>): Promise<T> {
    const epoch = this.epoch;
    const value = await work();
    if (epoch !== this.epoch) throw new ApiFailure(409, 'STALE_RESPONSE');
    return value;
  }
}
export interface OwnAnswer {
  questionId: string;
  optionIds: string[];
  revision: number;
  acceptedAt: string
}
export interface Feedback {
  status: string;
  correctOptionIds: string[]
}
export interface SafeQuestion {
  id: string;
  ordinal: number;
  text: string;
  choiceType: 'SINGLE' | 'MULTIPLE';
  options: { id: string; text: string }[];
  state: 'OPEN' | 'CLOSED';
  openedAt: string;
  deadline: string | null;
  closeReason: string | null
}
export interface HistoryItem extends Omit<SafeQuestion, 'id' | 'state' | 'openedAt' | 'deadline'> {
  questionId: string;
  ownAnswer: OwnAnswer | null;
  feedback: Feedback | null
}
export interface PersonalResult {
  hidden: boolean;
  correctCount?: number;
  partialCount?: number;
  incorrectCount?: number;
  unansweredCount?: number;
  ungradedCount?: number;
  denominator?: number;
  percentage?: number | null
}
export interface Stats {
  expectedCount: number;
  answeredCount: number;
  pendingCount: number;
  correctCount: number | null;
  partialCount: number | null;
  incorrectCount: number | null;
  ungradedCount: number;
  optionCounts?: { optionId: string; count: number }[]
}
interface CommonSnapshot {
  activationId: string;
  callId: string;
  quizId: string | null;
  serverTime: string;
  controlVersion: number;
  allowedActions: string[];
  quiz: {
    title: string;
    state: 'DRAFT' | 'READY' | 'RUNNING' | 'COMPLETED' | 'CANCELLED';
    totalQuestions: number;
    timerMode: string;
    revealPolicy: string;
    allowChange: boolean
  } | null;
  currentQuestion: SafeQuestion | null;
  quizDeadline: string | null;
  ownAnswer: OwnAnswer | null;
  feedback: Feedback | null;
  personalResult: PersonalResult | null;
  feedbackHistory: HistoryItem[];
  historyPage: { hasMore: boolean; nextBeforeOrdinal: number | null };
  terminalReason: string | null;
}
export interface ParticipantSnapshot extends CommonSnapshot {
  role: 'speaker';
  viewVersion: { controlVersion: number; answerRevision: number }
}
export interface ModeratorSnapshot extends CommonSnapshot {
  role: 'moderator';
  stateVersion: number;
  moderatorStats: Stats | null;
  roster: { observedAt: string | null; stale: boolean };
  platformStatus: { sdkStatus: string; reconcilePending: boolean }
}
export type Snapshot = ParticipantSnapshot | ModeratorSnapshot;
export function serverClockOffset(
  serverTime: string,
  requestStart: number,
  requestEnd: number
): number {
  return Date.parse(serverTime) - (requestStart + requestEnd) / 2;
}
export function countdownSeconds(deadline: string, clientNow: number, offset: number): number {
  return Math.max(0, Math.ceil((Date.parse(deadline) - clientNow - offset) / 1000));
}

/** Incremental SSE parser: chunk boundaries, CR/LF and multiline data; bounded frame size. */
export class SseParser {
  private buffer = '';
  private data: string[] = [];
  private size = 0;
  feed(chunk: string): string[] {
    this.buffer += chunk;
    if (this.buffer.length + this.size > 65536) throw new ApiFailure(503, 'STREAM_FRAME_LIMIT');
    const frames: string[] = [];
    for (; ;) {
      const at = this.buffer.search(/[\r\n]/);
      if (at < 0 || (this.buffer[at] === '\r' && at === this.buffer.length - 1)) break;
      const line = this.buffer.slice(0, at);
      const skip = this.buffer[at] === '\r' && this.buffer[at + 1] === '\n' ? 2 : 1;
      this.buffer = this.buffer.slice(at + skip);
      if (!line) {
        if (this.data.length) frames.push(this.data.join('\n'));
        this.data = [];
        this.size = 0;
      }
      else if (line.startsWith('data:')) {
        const value = line.slice(5).replace(/^ /, '');
        this.data.push(value);
        this.size += value.length;
      }
    }
    return frames;
  }
}
export function newerSnapshot(previous: Snapshot | null, incoming: Snapshot): boolean {
  if (!previous || previous.quizId !== incoming.quizId || previous.role !== incoming.role)
    return true;
  if (previous.role === 'moderator' && incoming.role === 'moderator')
    return incoming.stateVersion >= previous.stateVersion;
  if (previous.role === 'speaker' && incoming.role === 'speaker')
    return incoming.viewVersion.controlVersion > previous.viewVersion.controlVersion ||
      incoming.viewVersion.controlVersion === previous.viewVersion.controlVersion &&
      incoming.viewVersion.answerRevision >= previous.viewVersion.answerRevision;
  return true;
}

/** Grant only in memory and Authorization. Every retry preserves the exact requestId and payload. */
export class QuizApi {
  private readonly sdk: PluginSdk<SecureLaunchParams>;
  private readonly origin: string;
  private context: SecureLaunchContext | null = null;
  private refreshing: Promise<SecureLaunchContext> | null = null;
  private controllers = new Set<AbortController>();
  private closed = false;
  onContextChange: () => void = () => { };
  onAccessDenied: () => void = () => { };
  private abortConnections(except?: AbortController): void {
    for (const controller of this.controllers)
      if (controller !== except) controller.abort(new ApiFailure(409, 'STALE_RESPONSE'));
  }
  constructor(sdk: PluginSdk<SecureLaunchParams>, trustedHostOrigin: string) {
    this.sdk = sdk;
    this.origin = trustedHostOrigin;
  }
  async launch(force = false): Promise<SecureLaunchContext> {
    if (this.closed) throw new ApiFailure(503, 'SESSION_CLOSED');
    if (!force && this.context && Date.parse(this.context.expiresAt) > Date.now() + 30000)
      return this.context;
    if (!this.refreshing)
      this.refreshing = this.sdk
        .getLaunchParams()
        .then(next => {
          if (this.closed) throw new ApiFailure(503, 'SESSION_CLOSED');
          const old = this.context;
          if (
            old &&
            (old.activationId !== next.activationId ||
              old.runtimeCallId !== next.runtimeCallId ||
              old.roomId !== next.roomId ||
              old.subjectId !== next.subjectId)
          )
            throw new ApiFailure(403, 'CONTEXT_CHANGED');
          if (next.pluginId !== 'quiz' || Date.parse(next.expiresAt) <= Date.now())
            throw new ApiFailure(401, 'CONTEXT_EXPIRED');
          this.context = next;
          if (
            old &&
            JSON.stringify([old.platformRole, old.platformPermissions, old.identity]) !==
            JSON.stringify([next.platformRole, next.platformPermissions, next.identity])
          ) {
            this.abortConnections();
            this.onContextChange();
          }
          return next;
        })
        .catch(error => {
          this.context = null;
          this.abortConnections();
          this.onContextChange();
          throw error;
        })
        .finally(() => {
          this.refreshing = null;
        });
    return this.refreshing;
  }
  private url(context: SecureLaunchContext, path: string): string {
    const base = new URL(context.apiBaseUrl);
    if (
      base.protocol !== 'https:' ||
      base.origin !== this.origin ||
      base.username ||
      base.password ||
      base.search ||
      base.hash ||
      base.pathname !== '/apps/plugin-quiz/api/v1' ||
      !path.startsWith('/') ||
      path.startsWith('//') ||
      /[\\%]/.test(path)
    )
      throw new ApiFailure(503, 'INVALID_API_BASE');
    const prefix = base.href + '/activations/' + encodeURIComponent(context.activationId);
    const destination = new URL(prefix + path);
    if (!destination.href.startsWith(prefix + '/')) throw new ApiFailure(503, 'INVALID_API_BASE');
    return destination.href;
  }
  async request<T>(path: string, method = 'GET', body?: unknown, signal?: AbortSignal): Promise<T> {
    const serialized = body === undefined ? undefined : JSON.stringify(body);
    for (let attempt = 0; ; attempt++) {
      const context = await this.launch();
      const controller = new AbortController();
      this.controllers.add(controller);
      const abort = () => controller.abort();
      signal?.addEventListener('abort', abort, { once: true });
      if (signal?.aborted) abort();
      const timer = setTimeout(abort, 10000);
      try {
        const response = await fetch(this.url(context, path), {
          method,
          body: serialized,
          signal: controller.signal,
          credentials: 'omit',
          cache: 'no-store',
          redirect: 'error',
          headers: {
            Authorization: 'Bearer ' + context.accessToken,
            ...(serialized ? { 'Content-Type': 'application/json' } : {})
          }
        });
        if (response.status === 401 && attempt === 0) {
          await this.launch(true);
          continue;
        }
        if (!response.ok) {
          if ([401, 403].includes(response.status)) {
            this.context = null;
            this.abortConnections(controller);
            this.onAccessDenied();
          }
          const problem = await response.json().catch(() => ({}));
          throw new ApiFailure(
            response.status,
            typeof problem.code === 'string' && /^[A-Z_]{1,100}$/.test(problem.code)
              ? problem.code
              : 'REQUEST_FAILED',
            problem.fieldErrors
          );
        }
        const value = await response.json() as T;
        if (controller.signal.reason instanceof ApiFailure) throw controller.signal.reason;
        return value;
      } catch (error) {
        if (controller.signal.reason instanceof ApiFailure) throw controller.signal.reason;
        if (
          signal?.aborted ||
          this.closed ||
          attempt >= 2 || error instanceof ApiFailure && error.status < 500) throw error;
        await new Promise(resolve => setTimeout(resolve, 200 * (attempt + 1)));
      } finally {
        clearTimeout(timer);
        signal?.removeEventListener('abort', abort);
        this.controllers.delete(controller);
      }
    }
  }
  async stream(
    signal: AbortSignal,
    hint: () => void,
    connected: (value: boolean) => void
  ): Promise<void> {
    const context = await this.launch(true);
    const controller = new AbortController();
    this.controllers.add(controller);
    const abort = () => controller.abort();
    signal.addEventListener('abort', abort, { once: true });
    if (signal.aborted) abort();
    let reader: ReadableStreamDefaultReader<Uint8Array> | undefined;
    const expiry = setTimeout(
      abort,
      Math.max(1, Date.parse(context.expiresAt) - Date.now() - 10000)
    );
    try {
      const response = await fetch(this.url(context, '/events'), {
        signal: controller.signal,
        credentials: 'omit',
        cache: 'no-store',
        redirect: 'error',
        headers: { Authorization: 'Bearer ' + context.accessToken, Accept: 'text/event-stream' }
      });
      if (
        !response.ok ||
        !response.headers.get('content-type')?.startsWith('text/event-stream') ||
        !response.body
      ) {
        if ([401, 403].includes(response.status)) {
          this.context = null;
          this.abortConnections();
          this.onAccessDenied();
        }
        throw new ApiFailure(response.status, 'STREAM_UNAVAILABLE');
      }
      connected(true);
      reader = response.body.getReader();
      const decoder = new TextDecoder();
      const parser = new SseParser();
      hint();
      for (; ;) {
        const part = await reader.read();
        if (part.done) break;
        for (const data of parser.feed(decoder.decode(part.value, { stream: true }))) {
          const message = JSON.parse(data);
          if (message.activationId !== context.activationId || message.schemaVersion !== 1)
            throw new ApiFailure(503, 'INVALID_STREAM');
          if (message.type === 'access.revoked' || message.type === 'activation.ended') {
            this.context = null;
            this.abortConnections();
            this.onAccessDenied();
            hint();
            throw new ApiFailure(403, 'ACCESS_REVOKED');
          }
          if (message.type === 'state.changed' || message.type === 'sync.required') hint();
        }
      }
    } finally {
      connected(false);
      clearTimeout(expiry);
      abort();
      await reader?.cancel().catch(() => { });
      reader?.releaseLock();
      signal.removeEventListener('abort', abort);
      this.controllers.delete(controller);
    }
  }
  destroy(): void {
    this.closed = true;
    this.context = null;
    for (const controller of this.controllers) controller.abort();
    this.controllers.clear();
    this.sdk.destroy();
  }
}
