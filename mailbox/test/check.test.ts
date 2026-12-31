import { describe, expect, it } from "vitest";
import schema from "../format/format.schema.json";
import { checkDocument, HINTS, toMinor, TYPES } from "../src/check";
import { schemaOf } from "../src/muse";

const TODAY = "2026-12-31";
const load = <T>(files: Record<string, unknown>) =>
  Object.entries(files).map(([path, file]) => [path.replace(/.*\/|\.json$/g, ""), file as T] as const);

const valid = load<Record<string, unknown>>(
  import.meta.glob("../examples/valid/*.json", { eager: true, import: "default" }),
);
const invalid = load<{ document: unknown; problems: unknown[] }>(
  import.meta.glob("../examples/invalid/*.json", { eager: true, import: "default" }),
);

type Rule = { $ref?: string; type?: string; properties?: Record<string, Rule>; items?: Rule };
const defs = schema.$defs as unknown as Record<string, Rule>;

/** Every field that a type has, such as `transactions.extra.label`. */
function fieldsOf(given: Rule, at: string): string[] {
  const rule = given.$ref ? defs[given.$ref.replace("#/$defs/", "")]! : given;
  if (rule.items) return [at, ...fieldsOf(rule.items, at)];
  if (!rule.properties) return [at];
  return Object.entries(rule.properties).flatMap(([name, one]) => fieldsOf(one, at ? `${at}.${name}` : name));
}

function fieldsIn(value: unknown, at: string): string[] {
  if (Array.isArray(value)) return [at, ...value.flatMap((one) => fieldsIn(one, at))];
  if (typeof value !== "object" || value === null) return [at];
  return Object.entries(value).flatMap(([name, one]) => fieldsIn(one, at ? `${at}.${name}` : name));
}

describe("the format", () => {
  it("has examples to test with", () => {
    expect(valid).toHaveLength(2 * TYPES.length);
    expect(invalid.length).toBeGreaterThan(40);
  });

  it.each(valid)("takes %s", (_, document) => {
    expect(checkDocument(document, TODAY)).toEqual([]);
  });

  it.each(invalid)("refuses %s", (_, { document, problems }) => {
    expect(checkDocument(document, TODAY)).toEqual(problems);
  });

  it.each(TYPES)("shows every field of %s in its full example", (type) => {
    const [, example] = valid.find(([name]) => name === `${type}-full`)!;
    const missing = new Set(fieldsOf(defs[type]!, "")).difference(new Set(fieldsIn(example, "")));
    expect([...missing]).toEqual([]);
  });

  it("takes tomorrow, which it may be already where the user is", () => {
    const [, example] = valid.find(([name]) => name === "statement-minimal")!;
    const on = (date: string) => ({ ...example, transactions: [{ date, amount: "-1", description: "Shop" }] });
    expect(checkDocument(on("2027-01-01"), TODAY)).toEqual([]);
    expect(checkDocument(on("2027-01-02"), TODAY)).toHaveLength(1);
  });

  it("has a hint for every problem in the examples", () => {
    const codes = invalid.flatMap(([, { problems }]) => (problems as { code: string }[]).map(({ code }) => code));
    expect(new Set(codes)).toEqual(new Set(Object.keys(HINTS)));
  });

  it("gives all that a type's schema refers to", () => {
    for (const type of TYPES) {
      const part = schemaOf(type) as { $defs: object };
      for (const [, name] of JSON.stringify(part).matchAll(/"#\/\$defs\/(\w+)"/g)) {
        expect(part.$defs).toHaveProperty(name!);
      }
    }
  });

  it("counts whole agorot", () => {
    expect(["1", "1.5", "-0.05", "999999999999.99"].map(toMinor)).toEqual([100n, 150n, -5n, 99999999999999n]);
  });
});
