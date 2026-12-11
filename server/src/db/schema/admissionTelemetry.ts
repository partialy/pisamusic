export type Admission = { mode: "FAST" | "FULL"; dialect: string; durationMs: number; at: number };
let admission: Admission | undefined;
export function recordSchemaAdmission(value: Admission) { admission=value; }

export const lastSchemaAdmission = () => admission;
