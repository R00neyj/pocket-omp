// The local copy under <agentDir>/pi-sync and the exchange with the repository. Git is used through plumbing
// commands on a bare repository: no working tree, so no line ending conversion, filters, hooks or symlinks.

import { spawn } from "node:child_process";
import { createHash } from "node:crypto";
import { existsSync } from "node:fs";
import { mkdir, readdir, readFile, rename, rm, stat, writeFile } from "node:fs/promises";
import { dirname, join } from "node:path";
import { setTimeout as sleep } from "node:timers/promises";
import {
	canonicalItem, FORMAT, FORMAT_BYTES, FORMAT_FILE, ITEM_PATH, SKILL_CHANGE_PATH, type Items, MAX_FILE,
	mergeItems, secretKind, skillName, validSkill,
} from "./format.ts";

export type Visibility = "private" | "public" | "unknown";
export type Remote = { url: string; visibility: (signal: AbortSignal) => Promise<Visibility> };

export type Held = { what: "memory" | "to-do"; kind: "key" | "password" };
export type Result = { held: Held[]; skipped: number; skillChanges: number } & (
	| { status: "ok"; pushed: boolean }
	| { status: "offline" | "public" | "unverified" | "format" | "error"; detail: string }
	/** A side that had items has none: nothing was changed. */
	| { status: "empty"; side: "mine" | "theirs" }
	| { status: "busy" }
);
export type Mode = "merge" | "union" | "allow-empty";

type Local = { items: Items; forgotten: string[]; dirty: boolean };
/** [skills] and [invalidSkills] are what the repository held at the last fetch. */
type State = { base?: string; skills: Record<string, string>; invalidSkills: string[]; last?: { at: string; status: string } };

export const errorCode = (error: unknown) => (error as NodeJS.ErrnoException | undefined)?.code;

export async function readJson<T>(path: string, fallback: T): Promise<T> {
	try {
		return JSON.parse(await readFile(path, "utf8"));
	} catch (error) {
		if (errorCode(error) === "ENOENT") return fallback;
		throw error;
	}
}

export async function writeAtomic(path: string, content: string, mode?: number) {
	await mkdir(dirname(path), { recursive: true });
	const temp = `${path}.${process.pid}.tmp`;
	await writeFile(temp, content, { mode });
	await rename(temp, path);
}
const writeJson = (path: string, value: unknown) => writeAtomic(path, `${JSON.stringify(value, null, 2)}\n`);

/** A lock folder shared by every omp process of this agent directory. */
async function locked<T>(path: string, signal: AbortSignal, run: () => Promise<T>): Promise<T> {
	await mkdir(dirname(path), { recursive: true });
	for (;;) {
		try {
			await mkdir(path);
			break;
		} catch (error) {
			if (errorCode(error) !== "EEXIST") throw error;
			if (await abandoned(path)) await rm(path, { recursive: true, force: true });
			else {
				signal.throwIfAborted();
				await sleep(50);
			}
		}
	}
	try {
		await writeFile(join(path, "pid"), String(process.pid));
		return await run();
	} finally {
		await rm(path, { recursive: true, force: true });
	}
}

async function abandoned(path: string): Promise<boolean> {
	try {
		const pid = Number(await readFile(join(path, "pid"), "utf8"));
		if (pid > 0) {
			process.kill(pid, 0);
			return false;
		}
	} catch (error) {
		if (errorCode(error) === "ESRCH") return true;
		if (errorCode(error) !== "ENOENT") return false;
	}
	// No pid yet: its owner is between the two writes, or died there.
	try {
		return Date.now() - (await stat(path)).mtimeMs > 10_000;
	} catch {
		return false;
	}
}

function git(repo: string, args: string[], signal: AbortSignal, input?: string, interactive = false): Promise<Buffer> {
	const env: Record<string, string | undefined> = { ...process.env, GIT_TERMINAL_PROMPT: "0" };
	for (const name of ["GIT_DIR", "GIT_WORK_TREE", "GIT_INDEX_FILE", "GIT_OBJECT_DIRECTORY"]) delete env[name];
	if (!interactive) env.GCM_INTERACTIVE = "never";
	const { promise, resolve, reject } = Promise.withResolvers<Buffer>();
	signal.throwIfAborted();
	const child = spawn("git", ["--git-dir", repo, "-c", "core.hooksPath=/dev/null", ...args], { env, signal, windowsHide: true });
	const out: Buffer[] = [];
	let err = "";
	child.stdout.on("data", chunk => out.push(chunk));
	child.stderr.on("data", chunk => (err += chunk));
	child.on("error", reject);
	child.on("close", code => (code === 0 ? resolve(Buffer.concat(out)) : reject(new Error(`git ${args[0]}: ${err.trim().slice(-300)}`))));
	child.stdin.on("error", () => {}); // The exit code says what went wrong.
	child.stdin.end(input ?? "");
	return promise;
}

type Tree = { items: Items; skills: Record<string, string>; invalid: Set<string>; skillChanges: number; format: string | undefined };

/** What [commit] holds of the format. Links, oversized and malformed files are in [invalid], never in the rest. */
async function readTree(repo: string, commit: string | undefined, signal: AbortSignal): Promise<Tree> {
	const tree: Tree = { items: {}, skills: {}, invalid: new Set(), skillChanges: 0, format: undefined };
	if (!commit) return tree;
	const wanted: { path: string; hash: string }[] = [];
	for (const line of (await git(repo, ["ls-tree", "-r", "-z", "-l", "--full-tree", commit], signal)).toString("utf8").split("\0")) {
		const match = /^(\d+) (\w+) ([0-9a-f]+) +(\d+|-)\t([\s\S]*)$/.exec(line);
		if (!match) continue;
		const [, mode, , hash, size, path] = match;
		if (path === "memories" || path === "todos") throw new Error(`"${path}" in the repository is not a folder`);
		if (SKILL_CHANGE_PATH.test(path)) tree.skillChanges++;
		if (path !== FORMAT_FILE && !ITEM_PATH.test(path) && !skillName(path)) continue;
		if ((mode === "100644" || mode === "100755") && Number(size) <= MAX_FILE) wanted.push({ path, hash });
		else tree.invalid.add(path);
	}
	const out = wanted.length ? await git(repo, ["cat-file", "--batch"], signal, wanted.map(file => `${file.hash}\n`).join("")) : Buffer.alloc(0);
	let at = 0;
	for (const { path } of wanted) {
		const end = out.indexOf(10, at);
		const size = Number(out.subarray(at, end).toString().split(" ")[2]);
		const bytes = out.subarray(end + 1, end + 1 + size);
		at = end + size + 2;
		let text: string;
		try {
			text = new TextDecoder("utf-8", { fatal: true, ignoreBOM: true }).decode(bytes);
		} catch {
			tree.invalid.add(path);
			continue;
		}
		const name = skillName(path);
		if (path === FORMAT_FILE) tree.format = text;
		else if (name) {
			if (validSkill(name, text)) tree.skills[name] = text;
			else tree.invalid.add(path);
		} else {
			const item = canonicalItem(path, text);
			if (item === undefined) tree.invalid.add(path);
			else tree.items[path] = item;
		}
	}
	return tree;
}

function formatProblem(tree: Tree): string | undefined {
	if (tree.invalid.has(FORMAT_FILE)) return `${FORMAT_FILE} is not a regular file`;
	if (tree.format === undefined) return;
	let format: unknown;
	try {
		format = (JSON.parse(tree.format) as { format?: unknown } | null)?.format;
	} catch {}
	if (format === FORMAT) return;
	return typeof format === "number" && format > FORMAT
		? `the repository has format ${format}, this extension knows ${FORMAT}: update it`
		: `${FORMAT_FILE} is unreadable`;
}

/** A commit of [changes] (null deletes) on top of [parent]. */
async function commit(repo: string, parent: string | undefined, changes: [string, string | null][], signal: AbortSignal): Promise<string> {
	const data = (text: string) => `data ${Buffer.byteLength(text)}\n${text}\n`;
	const ref = "refs/pisync/next";
	let stream = parent ? "" : `reset ${ref}\n`;
	stream += `commit ${ref}\ncommitter pi-sync <pi-sync@localhost> ${Math.floor(Date.now() / 1000)} +0000\n${data("sync from PC")}`;
	if (parent) stream += `from ${parent}\n`;
	for (const [path, content] of changes) stream += content === null ? `D ${path}\n` : `M 100644 inline ${path}\n${data(content)}`;
	// --force moves this local scratch ref only.
	await git(repo, ["fast-import", "--quiet", "--force"], signal, stream);
	return (await git(repo, ["rev-parse", ref], signal)).toString().trim();
}

const without = (items: Items, paths: Set<string>): Items => Object.fromEntries(Object.entries(items).filter(([path]) => !paths.has(path)));

export class Store {
	constructor(readonly root: string) {}

	private get repo() {
		return join(this.root, "repo.git");
	}
	private get localFile() {
		return join(this.root, "local.json");
	}
	private get stateFile() {
		return join(this.root, "state.json");
	}
	private get refusedFile() {
		return join(this.root, "refused.json");
	}
	/** The accepted skills, the folder omp reads. */
	get skillsDir() {
		return join(this.root, "skills");
	}

	local(): Promise<Local> {
		return readJson(this.localFile, { items: {}, forgotten: [], dirty: false });
	}
	state(): Promise<State> {
		return readJson(this.stateFile, { skills: {}, invalidSkills: [] });
	}

	/** Changes the local items. [change] may edit what it is given. */
	change<T>(change: (local: Local) => T, signal = AbortSignal.timeout(10_000)): Promise<T> {
		return locked(join(this.root, "items.lock"), signal, async () => {
			const local = await this.local();
			const result = change(local);
			await writeJson(this.localFile, local);
			return result;
		});
	}

	/** Forgets which commit both sides had, so that the next sync only unites. */
	async forgetBase() {
		const state = await this.state();
		delete state.base;
		await writeJson(this.stateFile, state);
	}

	/** Removes the clone and, when asked, everything that was synced here. */
	async disconnect(deleteCopy: boolean) {
		await rm(this.repo, { recursive: true, force: true });
		if (deleteCopy) {
			for (const path of [this.localFile, this.stateFile, this.refusedFile, this.skillsDir]) await rm(path, { recursive: true, force: true });
		} else await this.forgetBase();
	}

	/**
	 * Disconnects for another repository. When that one does not work, the returned call brings back what both sides
	 * had: without it the next sync would only unite, and what was deleted since the last would return. It also takes
	 * out what the other repository had already brought.
	 */
	async leave(): Promise<() => Promise<void>> {
		const state = await this.state();
		const local = await this.local();
		await this.disconnect(false);
		return async () => {
			// Set once something was fetched. Before that, the notes here are still only the user's.
			const mixed = (await this.state()).base !== undefined;
			await rm(this.repo, { recursive: true, force: true });
			await writeJson(this.stateFile, state);
			if (mixed) await this.change(now => Object.assign(now, local));
		};
	}

	async sync(remote: Remote, signal: AbortSignal, mode: Mode = "merge", interactive = false): Promise<Result> {
		const info = { held: [] as Held[], skipped: 0, skillChanges: 0 };
		let started = false;
		try {
			return await locked(join(this.root, "sync.lock"), signal, () => {
				started = true;
				return this.exchange(remote, signal, mode, interactive, info);
			});
		} catch (error) {
			// Out of time while another omp process was syncing.
			if (!started && signal.aborted) return { ...info, status: "busy" };
			return { ...info, status: "error", detail: signal.aborted ? "timed out" : (error as Error).message };
		}
	}

	private async exchange(remote: Remote, signal: AbortSignal, mode: Mode, interactive: boolean, info: { held: Held[]; skipped: number; skillChanges: number }): Promise<Result> {
		const repo = this.repo;
		if (!existsSync(join(repo, "objects"))) await git(repo, ["init", "--quiet", "--bare"], signal);
		// Rewritten so that nothing written into it (a URL rewrite, say) can redirect a push.
		await writeFile(join(repo, "config"), "[core]\n\trepositoryformatversion = 0\n\tbare = true\n");

		const remoteHead = async () => {
			const out = await git(repo, ["ls-remote", remote.url, "refs/heads/main"], signal, undefined, interactive);
			return /^([0-9a-f]+)\trefs\/heads\/main$/m.exec(out.toString())?.[1];
		};
		let head: string | undefined;
		try {
			head = await remoteHead();
		} catch (error) {
			return { ...info, status: "offline", detail: signal.aborted ? "timed out" : (error as Error).message };
		}

		for (let attempt = 1; ; attempt++) {
			if (head) {
				await git(repo, ["fetch", "--quiet", "--no-tags", remote.url, "+refs/heads/main:refs/pisync/head"], signal, undefined, interactive);
				head = (await git(repo, ["rev-parse", "refs/pisync/head"], signal)).toString().trim();
			}
			const state = await this.state();
			const theirs = await readTree(repo, head, signal);
			const problem = formatProblem(theirs);
			if (problem) return { ...info, status: "format", detail: problem };
			let baseCommit = mode === "union" ? undefined : state.base;
			if (baseCommit) {
				try {
					await git(repo, ["cat-file", "-e", `${baseCommit}^{commit}`], signal);
				} catch {
					signal.throwIfAborted();
					baseCommit = undefined;
				}
			}
			const base = await readTree(repo, baseCommit, signal);
			info.skipped = theirs.invalid.size;
			info.skillChanges = theirs.skillChanges;

			const snapshot = await this.local();
			// An unreadable item is not a deleted one: its path takes no part.
			const excluded = new Set([...theirs.invalid]);
			for (const [path, content] of Object.entries(snapshot.items)) {
				if (canonicalItem(path, content) !== content) excluded.add(path);
			}
			const mine = without(snapshot.items, excluded);
			const known = without(base.items, excluded);
			const other = theirs.items;

			if (mode === "merge" && Object.keys(known).length) {
				const forgotten = new Set(snapshot.forgotten);
				// Forgetting the last note on purpose is not a side that suddenly lost everything.
				const lost = Object.keys(known).some(path => !(path in mine) && !forgotten.has(path));
				if (!Object.keys(mine).length && lost && Object.keys(other).length) return { ...info, status: "empty", side: "mine" };
				if (!Object.keys(other).length && !theirs.invalid.size && Object.keys(mine).length) return { ...info, status: "empty", side: "theirs" };
			}

			const merged = mergeItems(known, mine, other);
			// What a tool changed since the snapshot counts as this side's change.
			const current = await this.change(local => {
				const now = without(local.items, excluded);
				const applied = mergeItems(mine, now, merged);
				local.items = { ...without(local.items, new Set(Object.keys(now))), ...applied };
				return { ...applied };
			}, signal);

			info.held = [];
			const changes: [string, string | null][] = [];
			for (const path of new Set([...Object.keys(merged), ...Object.keys(other)])) {
				const content = merged[path];
				if (content === other[path]) continue;
				const kind = content === undefined ? undefined : secretKind(JSON.parse(content).text);
				if (kind) info.held.push({ what: path.startsWith("memories/") ? "memory" : "to-do", kind });
				else changes.push([path, content ?? null]);
			}
			if (theirs.format === undefined) changes.push([FORMAT_FILE, FORMAT_BYTES]);

			const save = (commitHash: string | undefined, status: string) =>
				writeJson(this.stateFile, {
					base: commitHash,
					skills: theirs.skills,
					invalidSkills: [...theirs.invalid].map(skillName).filter(Boolean),
					last: { at: new Date().toISOString(), status },
				});
			const settle = () =>
				this.change(local => {
					local.dirty = Object.keys({ ...local.items, ...current }).some(path => local.items[path] !== current[path]);
					local.forgotten = local.forgotten.filter(path => !snapshot.forgotten.includes(path));
				}, signal);

			// The fetched head is now part of this side, whether or not the push succeeds.
			await save(head, "fetched");
			if (!changes.length) {
				await settle();
				await save(head, "ok");
				return { ...info, status: "ok", pushed: false };
			}
			const visibility = await remote.visibility(signal);
			if (visibility === "public") return { ...info, status: "public", detail: "the repository is public: nothing was sent" };
			if (visibility !== "private") return { ...info, status: "unverified", detail: "could not confirm that the repository is private: nothing was sent" };
			const next = await commit(repo, head, changes, signal);
			try {
				await git(repo, ["push", "--quiet", remote.url, `${next}:refs/heads/main`], signal, undefined, interactive);
			} catch (error) {
				const moved = await remoteHead();
				if (moved === head || attempt >= 3) throw error;
				head = moved;
				continue;
			}
			await git(repo, ["update-ref", "refs/pisync/head", next], signal);
			await settle();
			await save(next, "ok");
			return { ...info, status: "ok", pushed: true };
		}
	}

	// Skills from the repository wait here for the user's yes.

	async accepted(): Promise<Record<string, string>> {
		const out: Record<string, string> = {};
		let names: string[] = [];
		try {
			names = await readdir(this.skillsDir);
		} catch (error) {
			if (errorCode(error) !== "ENOENT") throw error;
		}
		for (const name of names) {
			try {
				out[name] = await readFile(join(this.skillsDir, name, "SKILL.md"), "utf8");
			} catch (error) {
				if (errorCode(error) !== "ENOENT") throw error;
			}
		}
		return out;
	}

	/** New, changed and deleted skills the user has not answered yet. */
	async pending(): Promise<{ name: string; old: string | undefined; next: string | undefined }[]> {
		const state = await this.state();
		if (!state.last) return []; // Never fetched: nothing is known to be deleted.
		const accepted = await this.accepted();
		const refused = await readJson<Record<string, string>>(this.refusedFile, {});
		return [...new Set([...Object.keys(state.skills), ...Object.keys(accepted)])]
			.filter(name => !state.invalidSkills.includes(name))
			.map(name => ({ name, old: accepted[name], next: state.skills[name] }))
			.filter(skill => skill.old !== skill.next && refused[skill.name] !== answerKey(skill.old, skill.next));
	}

	/** Applies or refuses exactly the text the user saw. */
	async answer(skill: { name: string; old: string | undefined; next: string | undefined }, yes: boolean) {
		if (!yes) {
			const refused = await readJson<Record<string, string>>(this.refusedFile, {});
			refused[skill.name] = answerKey(skill.old, skill.next);
			return writeJson(this.refusedFile, refused);
		}
		const folder = join(this.skillsDir, skill.name);
		if (skill.next === undefined) await rm(folder, { recursive: true, force: true });
		else await writeAtomic(join(folder, "SKILL.md"), skill.next);
	}
}

/** A refusal is of one content: of the new text, or of deleting the one in use. */
const answerKey = (old: string | undefined, next: string | undefined) =>
	createHash("sha256").update(next === undefined ? `delete\0${old}` : `text\0${next}`).digest("hex");
