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

/** How long the provider keeps this request's prompt cache: what the request asks for, else the usual five minutes. */
function lifetime(payload: any): number {
	const blocks = [...(Array.isArray(payload?.system) ? payload.system : []), ...(payload?.tools ?? [])];
	return blocks.some((block: any) => block?.cache_control?.ttl === "1h") ? 60 * MINUTE : 5 * MINUTE;
}

const MINUTE = 60_000;
/** Below this the summary costs about what it saves, and details would be lost for nothing. The assistant's chat goes on for days, so it is cut sooner. */
const WORTH = { companion: 15_000, task: 40_000 };

/** Each shared conversation's `CollabController`, by its session manager. */
const shares = new Map<any, any>();
let controllerClass: Promise<any> | undefined;

/**
 * The compiled omp does not hand `collab/*` to extensions, but it does hand out `InteractiveMode`, which owns a
 * `CollabController`. One is made, without a terminal, only to take that class from it. It must not take over the
 * conversation's hooks, so it gets a session where setting them does nothing.
 */
function collabClass(session: any): Promise<any> {
	controllerClass ??= import("@oh-my-pi/pi-coding-agent/modes/interactive-mode").then(({ InteractiveMode }: any) => {
		const inert = new Proxy(session, {
			get(target, key) {
				if (key === "setPromptDropped" || key === "attachSubagentObservers") return () => {};
				const value = Reflect.get(target, key, target);
				return typeof value === "function" ? value.bind(target) : value;
			},
		});
		return new InteractiveMode(inert, "0").collabController.constructor;
	});
	controllerClass.catch(() => (controllerClass = undefined));
	return controllerClass;
}

/**
 * The commands omp has only in its terminal screen that can run without one. Their results go to the app, not to the
 * model. omp's internals are imported as each command runs: after an update of omp that moves one, that command
 * fails and the rest of this extension still loads.
 */
function commands(pi: any) {
	const tell = (ctx: any, about: object) => report({ session: ctx.sessionManager.getSessionId(), ...about });
	const note = (ctx: any, key: string, text?: string) => tell(ctx, { notice: { key, text } });

	const share = async (ctx: any) => {
		const known = shares.get(ctx.sessionManager);
		if (known) return known;
		const { AgentRegistry } = await import("@oh-my-pi/pi-coding-agent/registry/agent-registry");
		const session: any = AgentRegistry.global().list().find((ref: any) => ref.session?.sessionManager === ctx.sessionManager)?.session;
		if (!session) throw new Error("this conversation's session was not found");
		const Controller = await collabClass(session);
		// What the host reads of omp's terminal screen.
		const controller = new Controller({
			session,
			sessionManager: session.sessionManager,
			settings: session.settings,
			eventBus: pi.events,
			collabHost: undefined,
			collabGuest: undefined,
			showStatus: (text: string) => tell(ctx, { notice: { text } }),
			updatePendingMessagesDisplay: () => {},
			statusLine: {
				setCollabStatus: () => {},
				facts: () => {
					const usage = session.getContextUsage?.();
					return { context: { tokens: usage?.tokens ?? 0, window: usage?.contextWindow ?? 0 } };
				},
			},
		});
		controller.startupComplete();
		// Who joined and left, and why a room ended.
		session.subscribe((event: any) => {
			if (event.type === "notice" && event.source === "collab") tell(ctx, { notice: { text: event.message } });
		});
		shares.set(ctx.sessionManager, controller);
		return controller;
	};

	const stop = async (ctx: any) => {
		const controller = shares.get(ctx.sessionManager);
		const hosting = controller?.host;
		await controller?.stop("host stopped");
		await note(ctx, hosting ? "stopped" : "off");
	};

	const collab = async (args: string, ctx: any) => {
		const input = args.trim();
		const [verb, relay] = input.split(/\s+/);
		if (verb === "stop") return stop(ctx);
		if (verb === "list") return note(ctx, "no_list");
		if (verb === "status") {
			const host = shares.get(ctx.sessionManager)?.host;
			if (!host) return note(ctx, "off");
			const view = host.access === "view";
			await tell(ctx, { share: { link: view ? host.webViewLink : host.webLink, readOnly: view } });
			return tell(ctx, { notice: { text: host.participants.map((p: any) => p.name).join(", ") } });
		}
		try {
			const view = verb === "view";
			const host = await (await share(ctx)).start({ access: view ? "view" : "control", relay: verb === "start" || view ? relay : input });
			await tell(ctx, { share: { link: view ? host.webViewLink : host.webLink, readOnly: view } });
		} catch (error: any) {
			await note(ctx, "failed", String(error?.message ?? error));
		}
	};

	pi.registerCommand("collab", { description: "Share this conversation by a link", handler: collab });
	pi.registerCommand("leave", { description: "Stop sharing", handler: (_args: string, ctx: any) => stop(ctx) });

	pi.registerCommand("btw", {
		description: "Ask on the side, outside the conversation",
		handler: async (args: string, ctx: any) => {
			const question = args.trim();
			if (!question) return note(ctx, "btw_usage");
			try {
				const { replyText } = await ctx.runEphemeralTurn({
					promptText: `A side question, apart from the task. Answer briefly from what this conversation holds.\n\n${question}`,
					tools: false,
				});
				await tell(ctx, { aside: replyText });
			} catch (error: any) {
				await tell(ctx, { notice: { text: String(error?.message ?? error) } });
			}
		},
	});

	/** omp's own prompt-writing commands, which `--trusted-extension` turns off along with the project's. */
	const bundled = (name: string, description: string, load: () => Promise<new (api: any) => any>) =>
		pi.registerCommand(name, {
			description,
			handler: async (args: string, ctx: any) => {
				const Command = await load();
				const prompt = await new Command({ cwd: ctx.cwd }).execute(args.split(/\s+/).filter(Boolean), ctx, args);
				if (prompt) pi.sendUserMessage(prompt);
			},
		});
	bundled("review", "Ask for a code review", async () => (await import("@oh-my-pi/pi-coding-agent/extensibility/custom-commands/bundled/review")).ReviewCommand);
	bundled("green", "Fix until CI passes", async () => (await import("@oh-my-pi/pi-coding-agent/extensibility/custom-commands/bundled/ci-green")).GreenCommand);

	/** A turn a guest asked for is not one of the app's, so ACP does not show it. */
	pi.on("agent_end", (event: any, ctx: any) => {
		if (ctx.agent?.kind === "sub" || !shares.get(ctx.sessionManager)?.host) return;
		const text = (message: any) =>
			typeof message.content === "string" ? message.content : message.content.filter((part: any) => part.type === "text").map((part: any) => part.text).join("");
		const asked = event.messages.filter((m: any) => m.role === "custom" && m.customType === "collab-prompt").map((m: any) => ({ from: m.details?.from, text: text(m) }));
		if (!asked.length) return;
		const reply = event.messages.filter((m: any) => m.role === "assistant").map(text).filter(Boolean).join("\n\n");
		tell(ctx, { guest: { asked, reply } });
	});
	pi.on("session_shutdown", (_event: any, ctx: any) => shares.get(ctx.sessionManager)?.shutdown("app closed"));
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
			if (messages < (/[\\/]companion$/.test(ctx.cwd) ? WORTH.companion : WORTH.task)) return;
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
		const cache = { sent: Date.parse(last.timestamp), lifetime: written.cttl?.ephemeral1h ? 60 * MINUTE : 5 * MINUTE };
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
