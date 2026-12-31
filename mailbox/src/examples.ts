import entries from "../examples/valid/entries-full.json";
import loan from "../examples/valid/loan-full.json";
import payslip from "../examples/valid/payslip-full.json";
import saving from "../examples/valid/saving-full.json";
import statement from "../examples/valid/statement-full.json";
import type { TYPES } from "./check";

/** One of each type with every field there is. All made up, and shown to Muse. */
export const EXAMPLES: Record<(typeof TYPES)[number], unknown> = { entries, statement, payslip, loan, saving };
