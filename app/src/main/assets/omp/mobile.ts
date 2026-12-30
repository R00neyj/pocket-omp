// Loaded into omp by the pocket-omp app. Rewritten at every start: edits here are lost.
// It tells the app what ACP does not carry, and compacts resting conversations in time.

const LINK = Symbol.for("sh.omp.app.link");
const shared = ((globalThis as any)[LINK] ??= { url: process.env.OMP_MOBILE_URL, token: process.env.OMP_MOBILE_TOKEN });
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
}
