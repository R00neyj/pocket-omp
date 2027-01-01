// pi-sync: the notes, to-dos and skills of the phone assistant on this computer, through a private GitHub
// repository. The format and merge rules are in format.ts and are shared with the Android app.

import type { ExtensionAPI, ExtensionContext, ToolDefinition } from "@oh-my-pi/pi-coding-agent";
import { lookup } from "@oh-my-pi/pi-coding-agent/config/registry";
import { rm } from "node:fs/promises";
import { homedir } from "node:os";
import { delimiter, join, resolve } from "node:path";
import { makeHome } from "./home.ts";
import { addTodo, finishTodo, forget, listTodos, notesBlock, remember } from "./notes.ts";
import { type Mode, readJson, type Remote, type Result, Store, writeAtomic } from "./sync.ts";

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
		...result.held.map(item => `비밀값(${item.kind === "key" ? "키" : "비밀번호"})으로 보이는 ${item.what === "memory" ? "메모" : "할 일"} 하나는 보내지 않았어요.`),
		...(result.skipped ? [`형식에 맞지 않는 파일 ${result.skipped}개는 건너뛰었어요.`] : []),
	];
	const failed = {
		offline: "저장소에 연결하지 못해 이 컴퓨터의 사본을 써요",
		public: "저장소가 공개 상태라 아무것도 보내지 않았어요",
		unverified: "저장소가 비공개인지 확인하지 못해 보내지 않았어요",
		format: "저장소 형식 때문에 아무것도 바꾸지 않았어요",
		error: "동기화하지 못했어요",
	};
	switch (result.status) {
		case "ok":
			return extra.length ? { text: extra.join("\n"), level: "warning" } : undefined;
		case "busy":
			return;
		case "empty":
			return { text: `${result.side === "mine" ? "이 컴퓨터" : "저장소"}의 메모와 할 일이 모두 없어져서 멈췄어요. /pi-sync 로 어떻게 할지 골라 주세요.`, level: "warning" };
		default: {
			// The two refusals say everything in their own words; the rest carry what git or the parser reported.
			const detail = result.status === "public" || result.status === "unverified" ? "" : `: ${result.detail}`;
			return { text: [`${failed[result.status]}${detail}`, ...extra].join("\n"), level: "warning" };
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
				if (waiting.length) ctx.ui.notify(`pi-sync: 확인을 기다리는 스킬이 ${waiting.length}개 있어요. /pi-sync 로 볼 수 있어요.`, "info");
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

	// The notes are put in front of the conversation of each request, as a user message: an injected extension
	// message would reach the model with a developer's authority. One snapshot per session keeps the bytes of
	// the prompt, and so the provider's cache, until the context is rebuilt anyway.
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
		return { messages: [message, ...event.messages] };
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
			const what = skill.next === undefined ? "삭제" : skill.old === undefined ? "새 스킬" : "변경";
			const text = [
				`스킬 "${skill.name}" (${what})`,
				...(skill.old === undefined && ctx.skills.some(loaded => loaded.name === skill.name) ? ["주의: 같은 이름의 스킬이 이미 있어요. 적용하면 이것이 대신 쓰여요."] : []),
				...(skill.old === undefined ? [] : ["", "===== 지금 내용 =====", visible(skill.old)]),
				...(skill.next === undefined ? [] : ["", "===== 새 내용 =====", visible(skill.next)]),
			].join("\n");
			// Read-only in effect: what is typed here is not used.
			if ((await ctx.ui.editor(`${skill.name}: 읽고 Enter (고친 내용은 반영되지 않아요)`, text)) === undefined) continue;
			const choice = await ctx.ui.select(`스킬 "${skill.name}" ${what}, 적용할까요?`, ["적용", "거절", "나중에"]);
			if (choice !== "적용" && choice !== "거절") continue;
			await store.answer(skill, choice === "적용");
			if (choice === "적용") ctx.ui.notify(`pi-sync: ${skill.name} 스킬을 적용했어요. 목록에는 새 대화부터 보여요.`, "info");
		}
	}

	async function status(ctx: ExtensionContext) {
		const { repo } = await config();
		if (!repo) return ctx.ui.notify("pi-sync: 연결되지 않았어요. /pi-sync <owner>/<repo>", "info");
		let result = await run(ctx, COMMAND_LIMIT, "merge", true);
		if (result?.status === "empty" && ctx.hasUI) {
			const choice = await ctx.ui.select(`${result.side === "mine" ? "이 컴퓨터" : "저장소"}의 메모와 할 일이 모두 없어졌어요`, ["남아 있는 것으로 되살리기", "모두 삭제하기", "나중에"]);
			if (choice === "남아 있는 것으로 되살리기") result = await run(ctx, COMMAND_LIMIT, "union", true);
			else if (choice === "모두 삭제하기") result = await run(ctx, COMMAND_LIMIT, "allow-empty", true);
		}
		const { items } = await store.local();
		const paths = Object.keys(items);
		const waiting = await store.pending();
		const lines = [
			`pi-sync: ${repo}${result?.status === "ok" ? " 동기화했어요." : ""}`,
			`메모 ${paths.filter(path => path.startsWith("memories/")).length}개, 할 일 ${paths.filter(path => path.startsWith("todos/")).length}개, 확인을 기다리는 스킬 ${waiting.length}개`,
			...(result?.skillChanges ? [`skill-changes ${result.skillChanges}개는 폰 앱에 든 스킬용이라 이 컴퓨터에서는 쓰지 않아요.`] : []),
		];
		ctx.ui.notify(lines.join("\n"), "info");
		if (waiting.length && ctx.hasUI) await review(ctx);
	}

	async function connect(ctx: ExtensionContext, repo: string) {
		const remote = github(repo);
		const visibility = await remote.visibility(AbortSignal.timeout(15_000));
		if (visibility !== "private") {
			const why = visibility === "public" ? "공개 저장소예요. 비공개 저장소만 쓸 수 있어요." : "비공개인지 확인하지 못했어요. 잠시 뒤에 다시 해 주세요.";
			return ctx.ui.notify(`pi-sync: ${why}`, "warning");
		}
		const previous = (await config()).repo;
		// Another repository has no commit in common with this copy.
		if (previous !== repo) await store.disconnect(false);
		await writeAtomic(configFile, `${JSON.stringify({ repo })}\n`);
		const result = await run(ctx, COMMAND_LIMIT, "merge", true);
		if (result && ["offline", "format", "error"].includes(result.status)) {
			if (previous === undefined) await rm(configFile, { force: true });
			else await writeAtomic(configFile, `${JSON.stringify({ repo: previous })}\n`);
			return ctx.ui.notify("pi-sync: 연결하지 않았어요.", "warning");
		}
		await status(ctx);
	}

	async function home(ctx: ExtensionContext) {
		const { folder, kept, bin } = await makeHome(homedir(), process.platform === "win32");
		const found = (process.env.PATH ?? "").split(delimiter).some(path => path && resolve(path) === bin);
		const lines = [
			`pi-sync: ${folder} 폴더를 준비했어요.${kept ? " 이미 있던 AGENTS.md는 그대로 뒀어요." : ""}`,
			found ? "터미널에서 pocket-pi 를 입력하면 포켓 파이와의 대화를 이어서 열어요." : `${bin} 폴더를 PATH에 넣으면 터미널에서 pocket-pi 로 열 수 있어요.`,
			...((await config()).repo ? [] : ["폰과 메모를 맞추려면 /pi-sync <owner>/<repo> 로 연결해 주세요."]),
		];
		ctx.ui.notify(lines.join("\n"), "info");
	}

	pi.registerCommand("pi-sync", {
		description: "폰의 포켓 파이와 메모·할 일·스킬 맞추기: <owner>/<repo> | home | off [delete]",
		handler: async (args, ctx) => {
			const [first, second] = args.trim().split(/\s+/);
			try {
				if (!first) await status(ctx);
				else if (first === "home" && !second) await home(ctx);
				else if (first === "off" && (!second || second === "delete")) {
					clearTimeout(timer);
					await rm(configFile, { force: true });
					await store.disconnect(second === "delete");
					ctx.ui.notify(`pi-sync: 연결을 끊었어요. ${second ? "이 컴퓨터의 사본도 지웠어요." : "이 컴퓨터의 사본은 남아 있어요."}`, "info");
				} else if (REPO.test(first) && !second) await connect(ctx, first);
				else ctx.ui.notify("pi-sync: /pi-sync <owner>/<repo> | /pi-sync | /pi-sync home | /pi-sync off [delete]", "info");
			} catch (error) {
				ctx.ui.notify(`pi-sync: ${(error as Error).message}`, "warning");
			}
		},
	});
}
