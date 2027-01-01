// Format 1 of the sync repository, the per-item merge and the secret patterns. Pure functions only.
// The Android app implements the same rules: a change here is a change of the contract.

export const FORMAT = 1;
export const FORMAT_FILE = "omp-sync.json";
export const FORMAT_BYTES = `${JSON.stringify({ format: FORMAT }, null, 2)}\n`;
export const MAX_FILE = 64 * 1024;
export const MAX_TEXT = 500;

export type Memory = { id: string; text: string; at: string };
export type Todo = { id: string; text: string; due: string | null; created: string; done: string | null };

export const ITEM_PATH = /^(memories|todos)\/([A-Za-z0-9-]{4,64})\.json$/;
const SKILL = /^skills\/([a-z0-9][a-z0-9-]{0,39})\/SKILL\.md$/;
export const SKILL_CHANGE_PATH = /^skill-changes\/[a-z0-9][a-z0-9-]{0,39}\.md$/;
/** Windows cannot make a folder of these names. */
const DEVICE = /^(con|prn|aux|nul|com\d|lpt\d)$/;

export const skillName = (path: string): string | undefined => {
	const name = SKILL.exec(path)?.[1];
	return name && !DEVICE.test(name) ? name : undefined;
};

export const isInstant = (value: unknown): value is string =>
	typeof value === "string" && /^\d{4}-\d\d-\d\dT\d\d:\d\d(:\d\d(\.\d{1,9})?)?Z$/.test(value) && !Number.isNaN(Date.parse(value));

export const isDate = (value: unknown): value is string => {
	if (typeof value !== "string" || !/^\d{4}-\d\d-\d\d$/.test(value)) return false;
	const time = Date.parse(`${value}T00:00:00Z`);
	return !Number.isNaN(time) && new Date(time).toISOString().startsWith(value);
};

/** The canonical bytes of an item: keys in the contract's order, 2 spaces, final newline. */
export function memoryBytes({ id, text, at }: Memory): string {
	return `${JSON.stringify({ id, text, at }, null, 2)}\n`;
}

export function todoBytes({ id, text, due, created, done }: Todo): string {
	return `${JSON.stringify({ id, text, due, created, done }, null, 2)}\n`;
}

/** The canonical form of the item file at [path], or undefined when it is not a valid item. */
export function canonicalItem(path: string, content: string): string | undefined {
	const match = ITEM_PATH.exec(path);
	if (!match) return;
	let value: Partial<Memory & Todo> | null;
	try {
		value = JSON.parse(content);
	} catch {
		return;
	}
	if (!value || value.id !== match[2] || typeof value.text !== "string" || value.text.length > MAX_TEXT) return;
	if (match[1] === "memories") return isInstant(value.at) ? memoryBytes(value as Memory) : undefined;
	if (!(value.due === null || isDate(value.due)) || !isInstant(value.created) || !(value.done === null || isInstant(value.done))) return;
	return todoBytes(value as Todo);
}

export function skillBytes(name: string, description: string, body: string): string {
	return `---\nname: ${JSON.stringify(name)}\ndescription: ${JSON.stringify(description)}\n---\n\n${body}`;
}

/** Whether a SKILL.md is what the contract says. Other frontmatter keys could change how omp loads it, so they are refused. */
export function validSkill(name: string, content: string): boolean {
	const match = /^---\r?\nname: (".*")\r?\ndescription: (".*")\r?\n---\r?\n\r?\n/.exec(content);
	if (!match) return false;
	try {
		return JSON.parse(match[1]) === name && typeof JSON.parse(match[2]) === "string";
	} catch {
		return false;
	}
}

/** Escapes what a terminal would act on or hide, so that the user reads the text omp will get. */
export const visible = (text: string) =>
	text.replace(/(?![\t\n])[\p{Cc}\p{Cf}\p{Zl}\p{Zp}\p{Default_Ignorable_Code_Point}]/gu, char => `\\u{${char.codePointAt(0)!.toString(16)}}`);

/** Which of two versions of one item that both changed stays. */
function resolve(a: string, b: string): string {
	// Both are canonical items.
	const x = JSON.parse(a) as Partial<Memory & Todo> & { text: string };
	const y = JSON.parse(b) as typeof x;
	if ("done" in x && !x.done !== !y.done) return x.done ? a : b;
	const first = Date.parse((x.at ?? x.created)!);
	const second = Date.parse((y.at ?? y.created)!);
	if (first !== second) return first > second ? a : b;
	if (x.text !== y.text) return x.text > y.text ? a : b;
	return a > b ? a : b;
}

/** Three-way merge of one item in canonical form; undefined stands for "not there". */
export function mergeItem(base: string | undefined, mine: string | undefined, theirs: string | undefined): string | undefined {
	if (mine === theirs || theirs === base) return mine;
	if (mine === base) return theirs;
	// Changed on both sides: a change wins over a deletion.
	if (mine === undefined) return theirs;
	if (theirs === undefined) return mine;
	return resolve(mine, theirs);
}

export type Items = Record<string, string>;

export function mergeItems(base: Items, mine: Items, theirs: Items): Items {
	const out: Items = {};
	for (const path of new Set([...Object.keys(base), ...Object.keys(mine), ...Object.keys(theirs)])) {
		const merged = mergeItem(base[path], mine[path], theirs[path]);
		if (merged !== undefined) out[path] = merged;
	}
	return out;
}

// The patterns of app/src/main/java/sh/omp/app/Secrets.kt. JavaScript has no possessive quantifiers; what is
// scanned here is at most MAX_TEXT long, so backtracking costs nothing.
const PLAIN = "[!#-&(-~]";
const SEPARATOR = `["']?\\s*(?::=|=>|[:=：])\\s*`;
const KEY_PATTERNS = [
	/-----BEGIN [A-Z0-9 ]{0,40}PRIVATE KEY(?: BLOCK)?-----/,
	new RegExp(
		"(?<![A-Za-z0-9_-])(?:" +
			"sk-(?=[A-Za-z_-]{0,200}[0-9])[A-Za-z0-9_-]{20,}" +
			"|(?:sk|rk)_(?:live|test)_[A-Za-z0-9]{16,}" +
			"|AIza[A-Za-z0-9_-]{30,}|ya29\\.[A-Za-z0-9_-]{20,}|GOCSPX-[A-Za-z0-9_-]{20,}" +
			"|(?:AKIA|ASIA)[A-Z0-9]{16}(?![A-Za-z0-9])" +
			"|gh[pousr]_[A-Za-z0-9]{30,}|github_pat_[A-Za-z0-9_]{30,}|glpat-[A-Za-z0-9_-]{20,}" +
			"|xox[abposr]-[A-Za-z0-9-]{10,}|xapp-[A-Za-z0-9-]{10,}" +
			"|(?:hf|npm|gsk)_[A-Za-z0-9]{30,}|xai-[A-Za-z0-9]{30,}" +
			"|eyJ[A-Za-z0-9_-]{5,}\\.[A-Za-z0-9_-]{5,}\\.[A-Za-z0-9_-]*" +
			")",
	),
	/(?<![A-Za-z])bearer\s+(?=[A-Za-z._~+/=-]{0,200}[0-9])[A-Za-z0-9._~+/=-]{16,}/i,
	/authorization["']?\s{0,20}[:=]\s{0,20}["']?basic\s{1,20}[A-Za-z0-9+/]{4,}/i,
	new RegExp(
		`(?:api[_-]?key|access[_-]?key|secret(?:[_-]?access)?[_-]?key|secret|token|API ?키|토큰)${SEPARATOR}["']?` +
			"(?=[A-Za-z._~+/=-]{0,200}[0-9])(?=[0-9._~+/=-]{0,200}[A-Za-z])[A-Za-z0-9._~+/=-]{8,}",
		"i",
	),
];
const PASSWORD_PATTERNS = [
	/:\/\/[^\s/?#:@]{0,100}:[^\s/?#]{1,200}(?=@)/,
	new RegExp(
		`(?:password|passwd|passcode|(?<![A-Za-z])pw|pwd(?!["']?\\s{0,20}[:=]\\s{0,20}["']?(?:[/~]|[A-Za-z]:))` +
			`|(?:비밀번호|비번|암호)[는은]?)${SEPARATOR}` +
			`(?:"[ !#-~]{1,200}"|'[ -&(-~]{1,200}'|${PLAIN}{3,})`,
		"i",
	),
	new RegExp(
		"(?:비밀번호|비번|암호)[는은가이를을]\\s{1,10}" +
			`(?:(?=${PLAIN}{0,200}?[0-9])(?=${PLAIN}{0,200}?[A-Za-z])${PLAIN}{4,}|[0-9]{4,}(?![A-Za-z0-9~-]))`,
		"i",
	),
];

/** The kind of secret [text] seems to hold. It knows shapes, not secrets: others pass. */
export function secretKind(text: string): "key" | "password" | undefined {
	if (KEY_PATTERNS.some(pattern => pattern.test(text))) return "key";
	if (PASSWORD_PATTERNS.some(pattern => pattern.test(text))) return "password";
}
