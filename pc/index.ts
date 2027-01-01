// pi-sync: the notes, to-dos and skills of the phone assistant on this computer, through a private GitHub
// repository. The format and merge rules are in format.ts and are shared with the Android app.

import type { ExtensionAPI, ExtensionContext, ToolDefinition } from "@oh-my-pi/pi-coding-agent";
import { lookup } from "@oh-my-pi/pi-coding-agent/config/registry";
import { rm } from "node:fs/promises";
import { homedir } from "node:os";
import { delimiter, join, resolve } from "node:path";
import { addToShell, addToWindowsPath, makeHome, profileOf, shellFile } from "./home.ts";
import { addTodo, finishTodo, forget, listTodos, notesBlock, remember, withNotes } from "./notes.ts";
import { type Mode, readJson, type Remote, type Result, Store, writeAtomic } from "./sync.ts";
import { texts } from "./texts.ts";

const START_LIMIT = 10_000;
/** How long the first prompt waits for the sync begun at start; after that it uses the local copy. */
const PROMPT_WAIT = 3_000;
/** session_shutdown handlers get two seconds. */
const END_LIMIT = 1_700;
const PUSH_DELAY = 5_000;
const COMMAND_LIMIT = 120_000;
const REPO = /^([A-Za-z0-9](?:[A-Za-z0-9-]{0,38}))\/([A-Za-z0-9._-]{1,100})$/;

function github(repo: string): Remote {
	return {
		url: `https://github.com/${repo}.git`,
		// Without credentials a private repository looks as if it were not there.
		async visibility(signal) {
			try {
				const { status } = await fetch(`https://api.github.com/repos/${repo}`, {
					headers: { Accept: "application/vnd.github+json", "User-Agent": "pi-sync" },
					redirect: "manual",
					signal,
				});
				return status === 404 ? "private" : status === 200 ? "public" : "unknown";
			} catch {
				return "unknown";
			}
		},
	};
}

/** What the result says to the user; undefined when there is nothing to tell. */
function describe(result: Result): { text: string; level: "info" | "warning" } | undefined {
	const extra = [
		...result.held.map(item => texts.held(item.kind, item.what)),
		...(result.skipped ? [texts.skipped(result.skipped)] : []),
	];
	switch (result.status) {
		case "ok":
			return extra.length ? { text: extra.join("\n"), level: "warning" } : undefined;
		case "busy":
			return;
		case "empty":
			return { text: texts.emptiedStopped(result.side), level: "warning" };
		default: {
			// The two refusals say everything in their own words; the rest carry what git or the parser reported.
			const detail = result.status === "public" || result.status === "unverified" ? "" : `: ${result.detail}`;
			return { text: [`${texts[result.status]}${detail}`, ...extra].join("\n"), level: "warning" };
		}
	}
}

/** Escapes what a terminal would act on or hide, so that the user reads the text omp will get. */
const visible = (text: string) =>
	text.replace(/[\x00-\x08\x0b-\x1f\x7f-\x9f\u200b-\u200f\u2028-\u202e\u2066-\u2069\ufeff]/g, char => `\\u${char.charCodeAt(0).toString(16).padStart(4, "0")}`);

export default function piSync(pi: ExtensionAPI) {
	const root = join(pi.pi.getAgentDir(), "pi-sync");
	const store = new Store(root);
	const configFile = join(root, "config.json");
	const config = () => readJson<{ repo?: string }>(configFile, {});

	// The accepted skills, and only those, are a skill folder of omp. The override lives in this process only.
	const directories = lookup("skills.customDirectories");
	if (!directories) pi.logger.warn("pi-sync: omp has no skills.customDirectories; synced skills are not loaded");
	else directories.override(pi.pi.settings, [...(directories.get(pi.pi.settings) as string[]), store.skillsDir]);

	let starting: Promise<unknown> | undefined;
	let timer: NodeJS.Timeout | undefined;
	let warned: string | undefined;

	/** Syncs when connected, and tells the user what is new. */
	async function run(ctx: ExtensionContext, limit: number, mode: Mode = "merge", interactive = false): Promise<Result | undefined> {
		const { repo } = await config();
		if (!repo) return;
		const result = await store.sync(github(repo), AbortSignal.timeout(limit), mode, interactive);
		const message = describe(result);
		// The same trouble is told once, unless the user asked.
		if (message && (interactive || message.text !== warned)) ctx.ui.notify(`pi-sync: ${message.text}`, message.level);
		warned = message?.text;
		return result;
	}

	const background = (ctx: ExtensionContext, work: Promise<unknown>) =>
		work.catch(error => {
			pi.logger.warn("pi-sync failed", { error: String(error) });
			ctx.ui.notify(`pi-sync: ${(error as Error).message}`, "warning");
		});

	function pushSoon(ctx: ExtensionContext) {
		clearTimeout(timer);
		timer = setTimeout(() => void background(ctx, run(ctx, COMMAND_LIMIT)), PUSH_DELAY);
		timer.unref?.();
	}

	pi.on("session_start", (_event, ctx) => {
		if (ctx.agent?.kind === "sub") return;
		starting = background(
			ctx,
			(async () => {
				await run(ctx, START_LIMIT);
				const waiting = await store.pending();
				if (waiting.length) ctx.ui.notify(`pi-sync: ${texts.skillsWaiting(waiting.length)}`, "info");
			})(),
		);
	});

	pi.on("session_shutdown", async (_event, ctx) => {
		if (ctx.agent?.kind === "sub") return;
		clearTimeout(timer);
		const { promise, resolve } = Promise.withResolvers<void>();
		const limit = setTimeout(resolve, END_LIMIT);
		await Promise.race([promise, background(ctx, store.local().then(local => (local.dirty ? run(ctx, END_LIMIT) : undefined)))]);
		clearTimeout(limit);
	});

	// The notes go into the conversation of each request as a user message: an injected extension message would
	// reach the model with a developer's authority. One snapshot per session keeps the bytes of the prompt, and so
	// the provider's cache, until the context is rebuilt anyway.
	const snapshots = new Map<string, { text: string | undefined; timestamp: number }>();
	pi.on("context", async (event, ctx) => {
		if (ctx.agent?.kind === "sub") return;
		const id = ctx.sessionManager.getSessionId();
		let notes = snapshots.get(id);
		if (!notes) {
			if (starting) {
				const { promise, resolve } = Promise.withResolvers<void>();
				const limit = setTimeout(resolve, PROMPT_WAIT);
				await Promise.race([starting, promise]);
				clearTimeout(limit);
				starting = undefined;
			}
			notes = { text: notesBlock((await store.local()).items), timestamp: Date.now() };
			snapshots.set(id, notes);
		}
		if (!notes.text) return;
		const message = { role: "user" as const, content: [{ type: "text" as const, text: notes.text }], attribution: "agent" as const, timestamp: notes.timestamp };
		return { messages: withNotes(event.messages, message) };
	});
	const refresh = (_event: unknown, ctx: ExtensionContext) => void snapshots.delete(ctx.sessionManager.getSessionId());
	pi.on("session_compact", refresh);
	pi.on("session_clear", refresh);

	const z = pi.zod;
	const tool = <T>(name: string, description: string, parameters: ToolDefinition["parameters"], changes: boolean, execute: (params: T) => Promise<string>) =>
		pi.registerTool({
			name,
			label: name,
			description,
			parameters,
			async execute(_id, params, _signal, _update, ctx) {
				const text = await execute(params as T);
				if (changes) pushSoon(ctx);
				return { content: [{ type: "text", text }], details: {} };
			},
		});
	const id = z.string().describe("The id shown in brackets");
	tool<{ text: string }>(
		"pi_remember",
		"Save a lasting note about the user that their phone assistant also sees. Only when the user asks to remember something. At most 500 characters. Never save secrets.",
		z.object({ text: z.string() }),
		true,
		({ text }) => remember(store, text),
	);
	tool<{ id: string }>("pi_forget", "Delete a note synced with the phone assistant, when the user asks.", z.object({ id }), true, params => forget(store, params.id));
	tool<{ text: string; due?: string }>(
		"pi_todo_add",
		"Add a to-do to the list shared with the user's phone assistant, when the user asks. Not for tracking your own work. At most 500 characters.",
		z.object({ text: z.string(), due: z.string().optional().describe("YYYY-MM-DD") }),
		true,
		({ text, due }) => addTodo(store, text, due),
	);
	tool<{ id: string }>("pi_todo_done", "Mark a to-do shared with the phone assistant done.", z.object({ id }), true, params => finishTodo(store, params.id));
	tool<{ includeDone?: boolean }>(
		"pi_todo_list",
		"List the to-dos shared with the user's phone assistant.",
		z.object({ includeDone: z.boolean().optional() }),
		false,
		({ includeDone }) => listTodos(store, includeDone ?? false),
	);

	/** Shows each waiting skill, old and new, and applies only what the user says yes to. */
	async function review(ctx: ExtensionContext) {
		for (const skill of await store.pending()) {
			const what = texts.change[skill.next === undefined ? "deleted" : skill.old === undefined ? "new" : "changed"];
			const text = [
				texts.skillTitle(skill.name, what),
				...(skill.old === undefined && ctx.skills.some(loaded => loaded.name === skill.name) ? [texts.skillShadows] : []),
				...(skill.old === undefined ? [] : ["", texts.skillOld, visible(skill.old)]),
				...(skill.next === undefined ? [] : ["", texts.skillNew, visible(skill.next)]),
			].join("\n");
			// Read-only in effect: what is typed here is not used.
			if ((await ctx.ui.editor(texts.skillRead(skill.name), text)) === undefined) continue;
			const choice = await ctx.ui.select(texts.skillAsk(skill.name, what), [texts.apply, texts.refuse, texts.later]);
			if (choice !== texts.apply && choice !== texts.refuse) continue;
			await store.answer(skill, choice === texts.apply);
			if (choice === texts.apply) ctx.ui.notify(`pi-sync: ${texts.skillApplied(skill.name)}`, "info");
		}
	}

	async function status(ctx: ExtensionContext) {
		const { repo } = await config();
		if (!repo) return ctx.ui.notify(`pi-sync: ${texts.notConnected}`, "info");
		let result = await run(ctx, COMMAND_LIMIT, "merge", true);
		if (result?.status === "empty" && ctx.hasUI) {
			const choice = await ctx.ui.select(texts.emptied(result.side), [texts.bringBack, texts.deleteAll, texts.later]);
			if (choice === texts.bringBack) result = await run(ctx, COMMAND_LIMIT, "union", true);
			else if (choice === texts.deleteAll) result = await run(ctx, COMMAND_LIMIT, "allow-empty", true);
		}
		const { items } = await store.local();
		const paths = Object.keys(items);
		const waiting = await store.pending();
		const lines = [
			`pi-sync: ${result?.status === "ok" ? texts.synced(repo) : repo}`,
			texts.counts(paths.filter(path => path.startsWith("memories/")).length, paths.filter(path => path.startsWith("todos/")).length, waiting.length),
			...(result?.skillChanges ? [texts.skillChanges(result.skillChanges)] : []),
		];
		ctx.ui.notify(lines.join("\n"), "info");
		if (waiting.length && ctx.hasUI) await review(ctx);
	}

	async function connect(ctx: ExtensionContext, repo: string) {
		const remote = github(repo);
		const visibility = await remote.visibility(AbortSignal.timeout(15_000));
		if (visibility !== "private") {
			return ctx.ui.notify(`pi-sync: ${visibility === "public" ? texts.repoPublic : texts.repoUnknown}`, "warning");
		}
		const previous = (await config()).repo;
		// Another repository has no commit in common with this copy.
		if (previous !== repo) await store.disconnect(false);
		await writeAtomic(configFile, `${JSON.stringify({ repo })}\n`);
		const result = await run(ctx, COMMAND_LIMIT, "merge", true);
		if (result && ["offline", "format", "error"].includes(result.status)) {
			if (previous === undefined) await rm(configFile, { force: true });
			else await writeAtomic(configFile, `${JSON.stringify({ repo: previous })}\n`);
			return ctx.ui.notify(`pi-sync: ${texts.connectFailed}`, "warning");
		}
		await status(ctx);
	}

	async function home(ctx: ExtensionContext) {
		const windows = process.platform === "win32";
		const { folder, kept, bin } = await makeHome(homedir(), windows, profileOf(pi.pi.getAgentDir()));
		const same = (path: string) => (windows ? resolve(path).toLowerCase() === bin.toLowerCase() : resolve(path) === bin);
		const lines = [`pi-sync: ${texts.homeReady(folder, kept)}`];
		if ((process.env.PATH ?? "").split(delimiter).some(path => path && same(path))) lines.push(texts.homeOpen);
		else {
			const file = windows ? undefined : shellFile(homedir(), process.env, process.platform);
			let added = false;
			if ((windows || file) && ctx.hasUI && (await ctx.ui.confirm(texts.pathTitle, texts.pathAsk(bin, file)))) {
				try {
					await (file ? addToShell(file) : addToWindowsPath(bin));
					added = true;
				} catch (error) {
					lines.push(texts.pathFailed((error as Error).message));
				}
			}
			lines.push(added ? texts.homeOpenNew : texts.homePath(bin));
		}
		if (!(await config()).repo) lines.push(texts.homeConnect);
		ctx.ui.notify(lines.join("\n"), "info");
	}

	pi.registerCommand("pi-sync", {
		description: texts.description,
		handler: async (args, ctx) => {
			const [first, second] = args.trim().split(/\s+/);
			try {
				if (!first) await status(ctx);
				else if (first === "home" && !second) await home(ctx);
				else if (first === "off" && (!second || second === "delete")) {
					clearTimeout(timer);
					await rm(configFile, { force: true });
					await store.disconnect(second === "delete");
					ctx.ui.notify(`pi-sync: ${texts.disconnected(second === "delete")}`, "info");
				} else if (REPO.test(first) && !second) await connect(ctx, first);
				else ctx.ui.notify("pi-sync: /pi-sync <owner>/<repo> | /pi-sync | /pi-sync home | /pi-sync off [delete]", "info");
			} catch (error) {
				ctx.ui.notify(`pi-sync: ${(error as Error).message}`, "warning");
			}
		},
	});
}
