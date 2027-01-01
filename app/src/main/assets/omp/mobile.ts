// Loaded into omp by the pocket-omp app. Rewritten at every start: edits here are lost.
// It tells the app what ACP does not carry, and compacts resting conversations in time.

const LINK = Symbol.for("sh.omp.app.link");
const shared = ((globalThis as any)[LINK] ??= { url: process.env.OMP_MOBILE_URL, token: process.env.OMP_MOBILE_TOKEN });
delete process.env.OMP_MOBILE_URL;
delete process.env.OMP_MOBILE_TOKEN;

function report(body: unknown): Promise<unknown> | undefined {
	if (!shared.url) return;
	return fetch(shared.url, {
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

const MINUTE = 60_000;

/** How long the provider keeps a prompt cache: an hour where that was asked for, else what omp knows of the model, else five minutes. */
const lifetime = (hour: boolean, model: { promptCache?: { short?: number } } | undefined): number => (hour ? 60 * MINUTE : (model?.promptCache?.short ?? 300) * 1000);

function asksForHour(payload: any): boolean {
	const blocks = [...(Array.isArray(payload?.system) ? payload.system : []), ...(payload?.tools ?? [])];
	return blocks.some((block: any) => block?.cache_control?.ttl === "1h");
}

/**
 * Tokens from which a resting conversation is compacted. The last 20,000 stay as they are, so below this little is
 * saved and details are lost for nothing. A short cache would have it done in every pause of a few minutes, often just
 * before the user goes on; there it takes as much as omp's own idle compaction does.
 */
const worth = (lifetime: number) => (lifetime >= 30 * MINUTE ? 50_000 : 200_000);

/**
 * Commands omp has only in its terminal screen that can run without one. Their results go to the app, not to the
 * model. omp's internals are imported as each command runs: after an update of omp that moves one, that command
 * says so and the rest of this extension still works.
 */
function commands(pi: any) {
	const tell = (ctx: any, about: object) => report({ session: ctx.sessionManager.getSessionId(), ...about });
	const fail = (ctx: any, error: any) => tell(ctx, { notice: { text: String(error?.message ?? error) } });

	pi.registerCommand("btw", {
		description: "Ask on the side, outside the conversation",
		handler: async (args: string, ctx: any) => {
			const question = args.trim();
			if (!question) return tell(ctx, { notice: { key: "btw_usage" } });
			try {
				const { replyText } = await ctx.runEphemeralTurn({
					promptText: `A side question, apart from the task. Answer briefly from what this conversation holds.\n\n${question}`,
					tools: false,
				});
				await tell(ctx, { aside: replyText });
			} catch (error: any) {
				await fail(ctx, error);
			}
		},
	});

	/** omp's own prompt-writing commands, which `--trusted-extension` turns off along with the project's. */
	const bundled = (name: string, description: string, load: () => Promise<new (api: any) => any>) =>
		pi.registerCommand(name, {
			description,
			handler: async (args: string, ctx: any) => {
				// omp writes what went wrong only to its log here.
				const ui = { ...ctx.ui, notify: (text: string) => void tell(ctx, { notice: { text } }) };
				try {
					const Command = await load();
					const prompt = await new Command({ cwd: ctx.cwd }).execute(args.split(/\s+/).filter(Boolean), { ...ctx, ui }, args);
					if (prompt) pi.sendUserMessage(prompt);
				} catch (error: any) {
					await fail(ctx, error);
				}
			},
		});
	bundled("review", "Ask for a code review", async () => (await import("@oh-my-pi/pi-coding-agent/extensibility/custom-commands/bundled/review")).ReviewCommand);
	bundled("green", "Fix until CI passes", async () => (await import("@oh-my-pi/pi-coding-agent/extensibility/custom-commands/bundled/ci-green")).GreenCommand);
}

export default function (pi: any) {
	commands(pi);
	const caches = new Map<string, { sent: number; lifetime: number }>();
	const due = new Map<string, { at: number; run: () => Promise<void> }>();
	let clock: ReturnType<typeof setInterval> | undefined;
	const wake = (id: string) => {
		if (due.delete(id)) report({ session: id, rest: null });
		if (due.size === 0) { clearInterval(clock); clock = undefined; }
	};
	/** A timer of the whole length would stand still while the phone sleeps. The app sets an alarm that wakes the phone at that time, and this looks at the clock. */
	const plan = (id: string, at: number, run: () => Promise<void>) => {
		due.set(id, { at, run });
		report({ session: id, rest: at });
		clock ??= setInterval(() => {
			for (const [session, rest] of due) {
				if (rest.at > Date.now()) continue;
				rest.at = Infinity; // Once.
				rest.run().finally(() => { if (due.get(session) === rest) wake(session); });
			}
		}, 2_000);
		(clock as any).unref?.();
	};

	/** Compacts a resting conversation while its prompt is still cached. Later, the next message would pay for reading all of it again. omp does this in the terminal only. */
	const rest = (ctx: any) => {
		const id = ctx.sessionManager.getSessionId();
		const cache = caches.get(id);
		if (!cache) return wake(id);
		const expires = cache.sent + cache.lifetime;
		plan(id, Math.round(expires - Math.max(MINUTE, cache.lifetime / 10)), async () => {
			// The phone may have slept past it.
			if (Date.now() > expires - 10_000 || !ctx.isIdle() || ctx.hasPendingMessages()) return;
			const usage = await ctx.getContextBreakdown?.();
			const messages = usage?.categories?.find((part: any) => part.id === "messages")?.tokens ?? 0;
			if (messages < worth(cache.lifetime)) return;
			try {
				await ctx.compact({ suppressContinuation: true });
			} catch {
				return; // Nothing older than the last turns to sum up.
			}
			await limits(ctx); // ACP does not tell the app about this one.
		});
	};

	/** After a restart the last answer still says when its cache was used, and for how long it is kept. */
	const remember = (ctx: any) => {
		const answers = (ctx.sessionManager.getBranch?.() ?? []).filter((entry: any) => entry?.type === "message" && entry.message?.role === "assistant").reverse();
		const last = answers[0];
		const written = answers.find((entry: any) => entry.message.usage?.cacheWrite > 0)?.message.usage;
		if (!last || !written) return;
		const cache = { sent: Date.parse(last.timestamp), lifetime: lifetime(!!written.cttl?.ephemeral1h, ctx.model) };
		if (!(cache.sent + cache.lifetime > Date.now())) return;
		caches.set(ctx.sessionManager.getSessionId(), cache);
		rest(ctx);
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
		remember(ctx);
	});
	pi.on("model_select", (_event: any, ctx: any) => limits(ctx));
	pi.on("before_provider_request", (event: any, ctx: any) => {
		if (ctx.agent?.kind !== "sub") caches.set(ctx.sessionManager.getSessionId(), { sent: Date.now(), lifetime: lifetime(asksForHour(event.payload), ctx.model) });
	});
	pi.on("session_shutdown", (_event: any, ctx: any) => wake(ctx.sessionManager.getSessionId()));
	pi.on("agent_start", (_event: any, ctx: any) => {
		wake(ctx.sessionManager.getSessionId());
		card(ctx, { state: "running" });
	});
	pi.on("agent_end", (event: any, ctx: any) => {
		const reason = event?.messages?.findLast?.((m: any) => m.role === "assistant")?.stopReason;
		card(ctx, { state: reason === "error" || reason === "aborted" ? "failed" : "done" });
		if (ctx.agent?.kind !== "sub") rest(ctx);
		return limits(ctx);
	});
	pi.on("tool_execution_start", (event: any, ctx: any) => {
		const about = event.args?.i ?? event.args?._i ?? event.args?.command ?? event.args?.path ?? "";
		card(ctx, { state: "running", tool: event.toolName, step: String(about).split("\n")[0].slice(0, 120) });
	});
}
