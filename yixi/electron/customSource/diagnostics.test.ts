import test from "node:test";
import assert from "node:assert/strict";
import {safeCustomSourceFields} from "./diagnosticFields.ts";
test("custom source diagnostics only contain allowlisted fields",()=>{
 const raw="https://example.com/private?token=secret";
 const fields=safeCustomSourceFields("failed",{customAction:"script_init",customVersion:"a".repeat(64),customCode:raw});
 assert.equal(fields.errorCode,"SCRIPT_RUNTIME_ERROR");
 assert.deepEqual(JSON.parse(fields.payloadJson),{action:"script_init",versionFingerprint:"a".repeat(16)});
 assert.ok(!JSON.stringify(fields).includes("secret"));
});
