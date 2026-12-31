/**
 * Checks a document by format.schema.json, and by what a schema can't say. The app does the same in
 * Kotlin; the files in examples/ keep the two alike. A problem tells where and what kind, and never
 * what was there.
 */
import schema from "../format/format.schema.json";

export type Problem = { at: string; code: ProblemCode };

export type ProblemCode =
  | "missing"
  | "unknown-field"
  | "wrong-type"
  | "not-allowed"
  | "bad-format"
  | "blank"
  | "too-long"
  | "too-many"
  | "too-few"
  | "out-of-range"
  | "impossible-date"
  | "future-date"
  | "must-be-positive"
  | "wrong-sign"
  | "goes-with-another"
  | "out-of-order"
  | "does-not-add-up";

/** What to do about each, for the one who sent it. */
export const HINTS: Record<ProblemCode, string> = {
  "missing": "This field is needed.",
  "unknown-field": "There's no such field. Put it in extra, as a label and a value.",
  "wrong-type": "It's another kind of value than the format has here. Amounts are strings.",
  "not-allowed": "It's none of the values the format lists.",
  "bad-format": "It isn't written the way the format says.",
  "blank": "It's empty. Leave the field out instead.",
  "too-long": "It's longer than the format allows.",
  "too-many": "There are more than the format allows. Split the document.",
  "too-few": "There has to be at least one.",
  "out-of-range": "The number is too small or too big.",
  "impossible-date": "There's no such day.",
  "future-date": "This day hasn't come yet. Israeli documents print the day before the month.",
  "must-be-positive": "It has to be more than zero.",
  "wrong-sign": "It has to have the same sign as amount.",
  "goes-with-another": "It needs the field that goes with it: see the format.",
  "out-of-order": "Days and payment numbers have to go up, each one once. A saving's history ends before its date.",
  "does-not-add-up":
    "opening and the transactions don't come to closing. Read them again. If that's really what's printed, put opening in extra instead.",
};

/** Enough to mend a document by, and not a page of them. */
const MAX_PROBLEMS = 50;
const MAX_NAME_SHOWN = 40;

type Rule = {
  $ref?: string;
  type?: string;
  const?: string;
  enum?: string[];
  pattern?: string;
  format?: string;
  "x-notFuture"?: boolean;
  minLength?: number;
  maxLength?: number;
  minimum?: number;
  maximum?: number;
  minItems?: number;
  maxItems?: number;
  items?: Rule;
  required?: string[];
  properties?: Record<string, Rule>;
};
type Fields = Record<string, unknown>;

const DEFS = schema.$defs as unknown as Record<string, Rule>;
export const TYPES = ["entries", "statement", "payslip", "loan", "saving"] as const;

const isFields = (value: unknown): value is Fields =>
  typeof value === "object" && value !== null && !Array.isArray(value);

/** Characters that don't show, which could hide a text from the user, or that turn the text around them. */
const HIDDEN =
  /[\u0000-\u001F\u007F-\u009F\u00AD\u034F\u061C\u115F\u1160\u17B4\u17B5\u180B-\u180F\u200B-\u200F\u2028-\u202E\u2060-\u206F\u2800\u3164\uFE00-\uFE0F\uFEFF\uFFA0\uFFF0-\uFFFB\u{E0000}-\u{E0FFF}]/gu;
const isBlank = (text: string) => text.replace(HIDDEN, "").replace(/\u00A0/g, " ").trim() === "";

const patterns = new Map<string, RegExp>();
function matches(pattern: string, text: string): boolean {
  let regex = patterns.get(pattern);
  if (!regex) patterns.set(pattern, (regex = new RegExp(pattern)));
  return regex.test(text);
}

function isRealDay(text: string): boolean {
  const day = new Date(`${text}T00:00:00Z`);
  return !Number.isNaN(day.getTime()) && day.toISOString().startsWith(text);
}

class Checker {
  readonly problems: Problem[] = [];

  /** Where the user is, it may be tomorrow already. */
  private readonly tomorrow: string;

  constructor(today: string) {
    const day = new Date(`${today}T00:00:00Z`);
    day.setUTCDate(day.getUTCDate() + 1);
    this.tomorrow = day.toISOString().slice(0, 10);
  }

  add(at: string, code: ProblemCode): void {
    if (this.problems.length < MAX_PROBLEMS) this.problems.push({ at, code });
  }

  check(value: unknown, given: Rule, at: string): void {
    const rule = given.$ref ? DEFS[given.$ref.replace("#/$defs/", "")]! : given;
    if (rule.const !== undefined) {
      if (value !== rule.const) this.add(at, "not-allowed");
      return;
    }
    switch (rule.type) {
      case "string":
        return this.string(value, rule, at);
      case "integer":
        if (typeof value !== "number" || !Number.isInteger(value)) return this.add(at, "wrong-type");
        if (value < (rule.minimum ?? 0) || value > (rule.maximum ?? 0)) this.add(at, "out-of-range");
        return;
      case "boolean":
        if (typeof value !== "boolean") this.add(at, "wrong-type");
        return;
      case "array":
        if (!Array.isArray(value)) return this.add(at, "wrong-type");
        if (value.length < (rule.minItems ?? 0)) return this.add(at, "too-few");
        if (value.length > (rule.maxItems ?? 0)) return this.add(at, "too-many");
        value.forEach((item, index) => this.check(item, rule.items!, `${at}[${index}]`));
        return;
      case "object":
        return this.fields(value, rule, at);
      default:
        throw new Error("The schema has a rule this doesn't know");
    }
  }

  private string(value: unknown, rule: Rule, at: string): void {
    if (typeof value !== "string") return this.add(at, "wrong-type");
    if (rule.enum) {
      if (!rule.enum.includes(value)) this.add(at, "not-allowed");
      return;
    }
    if (isBlank(value)) return this.add(at, "blank");
    if (value.length > (rule.maxLength ?? Infinity)) return this.add(at, "too-long");
    if (rule.pattern && !matches(rule.pattern, value)) return this.add(at, "bad-format");
    if (rule.format === "date" && !isRealDay(value)) return this.add(at, "impossible-date");
    // A month is over the same way: as text, 2026-12 comes before 2026-12-31.
    if (rule["x-notFuture"] && value > this.tomorrow) this.add(at, "future-date");
  }

  private fields(value: unknown, rule: Rule, at: string): void {
    if (!isFields(value)) return this.add(at, "wrong-type");
    const under = (name: string) => (at ? `${at}.${name}` : name);
    for (const name of rule.required ?? []) {
      if (!Object.hasOwn(value, name)) this.add(under(name), "missing");
    }
    for (const [name, item] of Object.entries(value)) {
      const known = Object.hasOwn(rule.properties!, name) ? rule.properties![name] : undefined;
      if (known) {
        this.check(item, known, under(name));
      } else {
        this.add(under(name.replace(/[^\w-]/g, "?").slice(0, MAX_NAME_SHOWN)), "unknown-field");
      }
    }
  }
}

/** Whole agorot or cents, of what matched the format. */
export function toMinor(money: string): bigint {
  const [whole = "", part = ""] = money.replace("-", "").split(".");
  const minor = BigInt(whole + part.padEnd(2, "0"));
  return money.startsWith("-") ? -minor : minor;
}

const list = (value: unknown) => (value ?? []) as Fields[];

/** What fields say of one another. Only for a document that follows the schema. */
function checkTogether(document: Fields, checker: Checker): void {
  const pair = (item: Fields, at: string, one: string, other: string) => {
    if ((item[one] === undefined) !== (item[other] === undefined)) {
      checker.add(at + (item[one] === undefined ? other : one), "goes-with-another");
    }
  };
  /** Days or numbers, each after the last one, and all [before] a day if one is given. */
  const goUp = (items: Fields[], at: string, by: "date" | "number", before?: string) => {
    items.forEach((item, index) => {
      const one = item[by] as string | number;
      const last = items[index - 1]?.[by] as string | number | undefined;
      if ((last !== undefined && one <= last) || (before !== undefined && one >= before)) {
        checker.add(`${at}[${index}].${by}`, "out-of-order");
      }
    });
  };
  switch (document.type) {
    case "entries":
      list(document.entries).forEach((entry, index) => {
        const at = `entries[${index}].`;
        const amounts = ["amount", "grossAmount", "netAmount"].filter((name) => name in entry);
        if (amounts.length === 0) checker.add(`${at}amount`, "missing");
        for (const name of amounts) {
          if (toMinor(entry[name] as string) === 0n) checker.add(at + name, "must-be-positive");
        }
      });
      break;
    case "statement": {
      const { from, to, opening, closing, currency } = document as Record<string, string | undefined>;
      if (from && to && from > to) checker.add("to", "out-of-order");
      let sum = 0n;
      let isOneCurrency = true;
      list(document.transactions).forEach((txn, index) => {
        const at = `transactions[${index}].`;
        const amount = toMinor(txn.amount as string);
        pair(txn, at, "originalAmount", "originalCurrency");
        pair(txn, at, "installment", "installments");
        if ((txn.installment as number) > (txn.installments as number)) {
          checker.add(`${at}installment`, "out-of-range");
        }
        if (txn.originalAmount !== undefined && toMinor(txn.originalAmount as string) * amount < 0n) {
          checker.add(`${at}originalAmount`, "wrong-sign");
        }
        if (txn.currency !== undefined && txn.currency !== currency) isOneCurrency = false;
        sum += amount;
      });
      const canAdd = isOneCurrency && opening !== undefined && closing !== undefined;
      if (canAdd && toMinor(opening) + sum !== toMinor(closing)) checker.add("closing", "does-not-add-up");
      break;
    }
    case "payslip":
      if (toMinor(document.gross as string) === 0n) checker.add("gross", "must-be-positive");
      break;
    case "loan": {
      const schedule = list(document.schedule);
      pair(document, "", "schedule", "scheduleOpening");
      const hasDates = schedule.some((one) => one.date !== undefined);
      const by = hasDates ? "date" : "number";
      const lacking = schedule.findIndex((one) => one[by] === undefined);
      if (lacking >= 0) checker.add(`schedule[${lacking}].${by}`, "missing");
      if (lacking < 0) goUp(schedule, "schedule", by);
      break;
    }
    case "saving":
      goUp(list(document.history), "history", "date", document.date as string);
      break;
  }
}

/** All that's wrong with a [document], or nothing. [today] is as in UTC, `2026-12-31`. */
export function checkDocument(document: unknown, today: string): Problem[] {
  const checker = new Checker(today);
  if (!isFields(document)) return [{ at: "", code: "wrong-type" }];
  if (!Object.hasOwn(document, "type")) return [{ at: "type", code: "missing" }];
  if (!(TYPES as readonly unknown[]).includes(document.type)) return [{ at: "type", code: "not-allowed" }];
  checker.check(document, DEFS[document.type as string]!, "");
  if (checker.problems.length === 0) checkTogether(document, checker);
  return checker.problems;
}
