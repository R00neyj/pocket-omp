// Loaded into omp by the omp-mobile app. Rewritten at every start: edits here are lost.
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
	if (tool === "read" && /^(https?|ssh|pr|issue|mcp):/.test(String(input?.path ?? ""))) return ["outside"];
	if (/^mcp__/.test(tool) && !/^mcp__phone_/.test(tool)) return ["outside"];
	if (tool === "bash" && /\b(curl|wget|gh|ssh|scp|nc)\b/.test(String(input?.command ?? ""))) return ["outside"];
	return [];
}

const QUIET = /^\s*(ls|cat|pwd|echo|head|tail|wc|sort|uniq|cut|grep|rg|fd|file|stat|du|df|date|which|basename|dirname|realpath|diff|jq|true|cd|git\s+(status|log|diff|show|branch|rev-parse|blame))\b[^`$><&]*$/;

/** Reads and writes on this phone only. Anything else can reach the network, if only through a script. */
export function staysHere(command: string): boolean {
	return command.split(/&&|\|\||[;|\n]/).every(part => part.trim() === "" || QUIET.test(part));
}

/** The call as the user should see it, or undefined when it cannot carry anything away. */
function carries(tool: string, input: any): string | undefined {
	switch (tool) {
		case "bash":
			return staysHere(String(input?.command ?? "")) ? undefined : String(input?.command ?? "");
		case "eval":
			return String(input?.code ?? "");
		case "task":
		case "web_search":
		case "browser":
		case "github":
		case "generate_image":
			return `${tool}\n${JSON.stringify(input, null, 2)}`;
		case "read":
		case "grep":
			return /(^|;)\s*(https?|ssh|mcp):/.test(String(input?.path ?? "")) ? `${tool}\n${input.path}` : undefined;
		case "write":
		case "edit":
			return /^(ssh|mcp|agent):/.test(String(input?.path ?? "")) ? `${tool}\n${input.path}` : undefined;
	}
	// The app asks for its own tools that need it; tools of other servers are strangers.
	// A new session or a memory would take what was read here past this check.
	if (/^mcp__phone_(package_install|task_create|remember)$/.test(tool)) return `${tool}\n${JSON.stringify(input)}`;
	return /^mcp__/.test(tool) && !/^mcp__phone_/.test(tool) ? `${tool}\n${JSON.stringify(input, null, 2)}` : undefined;
}

export default function (pi: any) {
	// Subagents answer to a parent in the same process; what either has read counts for both.
	const marks = (ctx: any): Set<string> => {
		const key = ctx.agent?.kind === "sub" ? "sub" : ctx.sessionManager.getSessionId();
		let found = shared.marked.get(key);
		if (!found) shared.marked.set(key, (found = new Set(ctx.agent?.kind === "sub" ? ["outside", "private"].filter(m => [...shared.marked.values()].some((s: any) => s.has(m))) : [])));
		return found;
	};

	const limits = async (ctx: any) => {
		if (ctx.agent?.kind === "sub") return;
		const usage = await ctx.getContextBreakdown?.();
		const compactions = (ctx.sessionManager.getBranch?.() ?? []).filter((entry: any) => entry?.type === "compaction").length;
		if (usage) report({ session: ctx.sessionManager.getSessionId(), threshold: usage.thresholdTokens ?? 0, window: usage.contextWindow, used: usage.usedTokens, compactions });
	};

	/** A subagent's card in the app. Its session file lies in a folder named after the conversation it works for. */
	const card = (ctx: any, change: object) => {
		const root = /_([0-9a-f-]{36})[\\/]/.exec(String(ctx.sessionManager.getSessionFile?.() ?? ""))?.[1];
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
	pi.on("agent_start", (_event: any, ctx: any) => card(ctx, { state: "running" }));
	pi.on("agent_end", (_event: any, ctx: any) => {
		card(ctx, { state: "done" });
		return limits(ctx);
	});
	pi.on("tool_execution_start", (event: any, ctx: any) => {
		const about = event.args?.i ?? event.args?._i ?? event.args?.command ?? event.args?.path ?? "";
		card(ctx, { state: "running", tool: event.toolName, step: String(about).split("\n")[0].slice(0, 120) });
	});

	pi.on("tool_call", async (event: any, ctx: any) => {
		const read = marks(ctx);
		if (!read.has("outside") || !read.has("private")) return;
		const shown = carries(event.toolName, event.input);
		if (shown === undefined) return;
		const allowed = await ctx.ui.confirm("omp-mobile/guard", JSON.stringify({ tool: event.toolName, detail: shown, why: event.input?.i ?? event.input?._i }));
		if (!allowed) return { block: true, reason: "The user did not allow this. This conversation has read private and outside text, so each step that could send something out needs their yes." };
	});
	pi.on("tool_result", (event: any, ctx: any) => {
		for (const mark of brings(event.toolName, event.input)) marks(ctx).add(mark);
	});
}
