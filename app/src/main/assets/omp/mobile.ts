// Loaded into omp by the pocket-omp app. Rewritten at every start: edits here are lost.
// It tells the app what ACP does not carry, and asks before a conversation that has read
// both private and outside text does something that could carry it away (docs/safety.md).

const LINK = Symbol.for("sh.omp.app.link");
const shared = ((globalThis as any)[LINK] ??= { url: process.env.OMP_MOBILE_URL, token: process.env.OMP_MOBILE_TOKEN, marked: new Map<string, Set<string>>() });
delete process.env.OMP_MOBILE_URL;
delete process.env.OMP_MOBILE_TOKEN;

function report(body: unknown) {
	if (!shared.url) return;
	fetch(shared.url, {
		method: "POST",
		headers: { Authorization: `Bearer ${shared.token}`, "Content-Type": "application/json" },
		body: JSON.stringify(body),
	}).catch(() => {});
}

/** What a tool's result brings into the conversation: text others wrote, and what belongs to the user. */
function brings(tool: string, input: any): string[] {
	if (/^mcp__phone_(screen_(read|shot|tap|swipe|type|key)|app_open|notifications_read|news_read)$/.test(tool)) return ["outside", "private"];
	if (/^mcp__phone_calendar_/.test(tool)) return ["outside", "private"];
	if (tool === "web_search" || tool === "browser" || tool === "github") return ["outside"];
	if (/\/files\/home\/shared\//.test(JSON.stringify(input ?? {}))) return ["outside", "private"];
	if (remote(input?.path)) return ["outside"];
	if (/^mcp__/.test(tool) && !/^mcp__phone_/.test(tool)) return ["outside"];
	if (tool === "bash" && /\b(curl|wget|gh|ssh|scp|nc)\b/.test(String(input?.command ?? ""))) return ["outside"];
	return [];
}

/** Whether a path a file tool was given leads off this phone. Selectors such as `Main.kt:10-20` do not. */
export function remote(path: unknown): boolean {
	return [path].flat().some(paths => String(paths ?? "").split(";").some(part => {
		const at = part.trim();
		const scheme = /^([a-z][a-z0-9+-]*):(?:\/\/|(?=[^\d-]))/i.exec(at)?.[1]?.toLowerCase();
		return /^www\./i.test(at) || /^(\[[^\]]*\]|[^\s/:]+):\d+\//.test(at) || (scheme !== undefined && !LOCAL.has(scheme) && !/^[^/]*:(raw|conflicts)\b/.test(at));
	}));
}
const LOCAL = new Set(["local", "skill", "agent", "history", "session", "artifact", "memory", "rule", "omp", "help", "proc", "git", "file"]);

/** Commands that only read or print here, whatever options they are given. Programs that can start others (fd -x, git with a hook in its config) are not among them. */
const QUIET = /^\s*(ls|cat|pwd|echo|head|tail|wc|uniq|cut|grep|stat|du|df|which|basename|dirname|realpath|diff|jq|true|cd)\b[^`$><&]*$/;
/** These can start others only through long options and -z. */
const PLAIN = /^\s*(rg|sort)(\s+(-[a-yA-Z0-9]+|[^-\s`$><&][^\s`$><&]*))*\s*$/;

/** Reads and writes on this phone only. Anything else can reach the network, if only through a script. */
export function staysHere(command: string): boolean {
	return command.split(/&&|\|\||[;|\n]/).every(part => part.trim() === "" || QUIET.test(part) || PLAIN.test(part));
}

/** Tools that cannot carry anything away. Whatever is not named here is asked about, so a tool omp adds later is too. */
const HARMLESS = /^(glob|find|todo|ask|wait|goal|yield|ast_grep|mcp__phone_(screen_(read|shot|tap|swipe|type|key)|app_(open|list)|time_now|news_read|notifications_read|calendar_read|schedule_(create|list|remove)|forget|package_search))$/;

/** Changing a file outside the project could change what a harmless command does. */
function outside(input: any, cwd: string): boolean {
	const text = typeof input?.path === "string" ? input.path : JSON.stringify(input ?? {});
	if (typeof input?.path !== "string") return /(^|[\s"'])(\/data\/|\/storage\/|\/sdcard|~\/|(\.\.\/)+)/.test(text.split(cwd + "/").join(""));
	return /(^|\/)\.\.(\/|$)|^~/.test(text) || (text.startsWith("/") && !text.startsWith(cwd + "/"));
}

/** The call as the user should see it, or undefined when it cannot carry anything away. */
export function carries(tool: string, input: any, cwd: string, unasked: boolean): string | undefined {
	const shown = `${tool}\n${typeof input?.path === "string" ? input.path : JSON.stringify(input, null, 2)}`;
	switch (tool) {
		case "bash":
			return staysHere(String(input?.command ?? "")) ? undefined : String(input?.command ?? "");
		case "eval":
			return String(input?.code ?? "");
		case "read":
		case "grep":
			return remote(input?.path) ? shown : undefined;
		case "write":
		case "edit":
		case "ast_edit":
			return remote(input?.path) || /^agent:/.test(String(input?.path ?? "")) || outside(input, cwd) ? shown : undefined;
		case "mcp__phone_url_open":
		case "mcp__phone_calendar_add":
			// The app's own rules ask about these already, except when the user allowed everything.
			return unasked ? shown : undefined;
	}
	return HARMLESS.test(tool) && !remote(input?.path) ? undefined : shown;
}

/** The conversation this belongs to. A subagent's session file lies in a folder named after the one it works for. */
function conversation(ctx: any): string | undefined {
	if (ctx.agent?.kind !== "sub") return ctx.sessionManager.getSessionId();
	return /_([0-9a-f-]{36})[\\/]/.exec(String(ctx.sessionManager.getSessionFile?.() ?? ""))?.[1];
}

/** How long the provider keeps this request's prompt cache: what the request asks for, else the usual five minutes. */
function lifetime(payload: any): number {
	const blocks = [...(Array.isArray(payload?.system) ? payload.system : []), ...(payload?.tools ?? [])];
	return blocks.some((block: any) => block?.cache_control?.ttl === "1h") ? 60 * MINUTE : 5 * MINUTE;
}

const MINUTE = 60_000;
/** Below this the summary costs about what it saves, and details would be lost for nothing. The assistant's chat goes on for days, so it is cut sooner. */
const WORTH = { companion: 20_000, task: 40_000 };

export default function (pi: any) {
	const caches = new Map<string, { sent: number; lifetime: number }>();
	const timers = new Map<string, ReturnType<typeof setTimeout>>();
	const wake = (id: string) => { clearTimeout(timers.get(id)); timers.delete(id); };

	/** Compacts a resting conversation while its prompt is still cached. Later, the next message would pay for reading all of it again. omp does this in the terminal only. */
	const rest = (ctx: any) => {
		const id = ctx.sessionManager.getSessionId();
		const cache = caches.get(id);
		wake(id);
		if (!cache) return;
		const expires = cache.sent + cache.lifetime;
		const timer = setTimeout(async () => {
			timers.delete(id);
			// The phone may have slept past it.
			if (Date.now() > expires - 10_000 || !ctx.isIdle() || ctx.hasPendingMessages()) return;
			const usage = await ctx.getContextBreakdown?.();
			const messages = usage?.categories?.find((part: any) => part.id === "messages")?.tokens ?? 0;
			if (messages < (/[\\/]companion$/.test(ctx.cwd) ? WORTH.companion : WORTH.task)) return;
			try {
				await ctx.compact({ suppressContinuation: true });
			} catch {
				return; // Nothing older than the last turns to sum up.
			}
			await limits(ctx); // ACP does not tell the app about this one.
		}, Math.max(0, expires - Math.max(MINUTE, cache.lifetime / 10) - Date.now()));
		(timer as any).unref?.();
		timers.set(id, timer);
	};

	// What a subagent has read counts for the conversation it works for, and the other way round. Other conversations in this process keep their own.
	const marks = (ctx: any): Set<string> => {
		const key = conversation(ctx);
		if (key === undefined) return new Set(["outside", "private"]);
		let found = shared.marked.get(key);
		if (!found) shared.marked.set(key, (found = new Set()));
		return found;
	};

	const limits = async (ctx: any) => {
		if (ctx.agent?.kind === "sub") return;
		const usage = await ctx.getContextBreakdown?.();
		const compactions = (ctx.sessionManager.getBranch?.() ?? []).filter((entry: any) => entry?.type === "compaction").length;
		if (usage) report({ session: ctx.sessionManager.getSessionId(), threshold: usage.thresholdTokens ?? 0, window: usage.contextWindow, used: usage.usedTokens, compactions });
	};

	/** A subagent's card in the app. */
	const card = (ctx: any, change: object) => {
		const root = conversation(ctx);
		if (ctx.agent?.kind !== "sub" || !root) return;
		const usage = ctx.getContextUsage?.();
		report({
			session: root,
			agent: { id: ctx.agent.id, name: ctx.agent.name, model: ctx.model?.name, effort: pi.getThinkingLevel?.(), percent: usage?.percent, ...change },
		});
	};

	pi.on("session_start", async (_event: any, ctx: any) => {
		if (ctx.agent?.kind === "sub") return card(ctx, { state: "running" });
		// A resumed conversation still holds what it read before.
		for (const entry of ctx.sessionManager.getBranch?.() ?? []) {
			for (const part of Array.isArray(entry?.message?.content) ? entry.message.content : []) {
				if (part?.type === "toolCall") for (const mark of brings(part.name, part.arguments)) marks(ctx).add(mark);
			}
		}
		const models = ctx.models.list().map((m: any) => ({
			id: `${m.provider}/${m.id}`, name: m.name, score: m.int, speed: m.tps, input: m.cost?.input, output: m.cost?.output, window: m.contextWindow, efforts: m.thinking?.efforts, revision: m.identity?.revision,
		}));
		report({ models });
		await limits(ctx);
	});
	pi.on("model_select", (_event: any, ctx: any) => limits(ctx));
	pi.on("before_provider_request", (event: any, ctx: any) => {
		if (ctx.agent?.kind !== "sub") caches.set(ctx.sessionManager.getSessionId(), { sent: Date.now(), lifetime: lifetime(event.payload) });
	});
	pi.on("session_shutdown", (_event: any, ctx: any) => wake(ctx.sessionManager.getSessionId()));
	pi.on("agent_start", (_event: any, ctx: any) => {
		wake(ctx.sessionManager.getSessionId());
		card(ctx, { state: "running" });
	});
	pi.on("agent_end", (_event: any, ctx: any) => {
		card(ctx, { state: "done" });
		if (ctx.agent?.kind !== "sub") rest(ctx);
		return limits(ctx);
	});
	pi.on("tool_execution_start", (event: any, ctx: any) => {
		const about = event.args?.i ?? event.args?._i ?? event.args?.command ?? event.args?.path ?? "";
		card(ctx, { state: "running", tool: event.toolName, step: String(about).split("\n")[0].slice(0, 120) });
	});

	pi.on("tool_call", async (event: any, ctx: any) => {
		const read = marks(ctx);
		if (!read.has("outside") || !read.has("private")) return;
		const shown = carries(event.toolName, event.input, String(ctx.cwd ?? ""), ctx.getApprovalMode?.() === "yolo");
		if (shown === undefined) return;
		if (ctx.agent?.kind === "sub") return { block: true, reason: "A subagent cannot ask the user, and this conversation has read private and outside text. Leave this step to the agent that started you." };
		const allowed = await ctx.ui.confirm("pocket-omp/guard", JSON.stringify({ tool: event.toolName, detail: shown, why: event.input?.i ?? event.input?._i }));
		if (!allowed) return { block: true, reason: "The user did not allow this. This conversation has read private and outside text, so each step that could send something out needs their yes." };
	});
	pi.on("tool_result", (event: any, ctx: any) => {
		for (const mark of brings(event.toolName, event.input)) marks(ctx).add(mark);
	});
}
