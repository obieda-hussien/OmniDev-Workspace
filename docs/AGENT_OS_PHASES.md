# The agent OS phases

The execution engine was built in numbered phases, and each phase left its own document. They are collected here in order, from structured planning through the P11 to P15 ledger, because the later phases assume the vocabulary of the earlier ones and reading them apart loses that.


## Structured planning and adaptive execution (P3)

Persistent agent tasks can decompose a complex request into a validated dependency plan. Ordinary chat stays outside
the task lifecycle. Atomic requests retain the existing minimal plan and make no planning model request. A request
with three deliverables, three acceptance items, or sufficient breadth/length uses structured generation.

### Generation and validation

`StructuredPlanGenerator` uses the same completion provider, credentials, model role and routing abstraction as the
run. `CompletionRequest` currently has no native response-schema option: the generator requests a JSON object and
decodes it strictly with the existing Kotlin serialization dependency. It accepts no prose extraction, tool calls,
unknown fields or hidden reasoning. One bounded schema repair is allowed. Failed generation leaves the prior plan
intact; a new task without a valid plan cannot dispatch work. The model can return one valid verification step when
it cannot decompose further. All generation/repair usage is charged through `TokenAccounting` and admitted against
the run budget and model context window. No global temperature or tool-choice setting changes.

Input contains a redacted objective, immutable original request excerpt, mandatory constraints, at most two recent
user messages, grouped capability names, the previous plan, completed keys and three bounded failure statuses.
It excludes full tool schemas, raw arguments/results, credentials and private model reasoning. Text and payloads are
bounded. `PlanValidator` rejects duplicate keys/dependencies, missing references, self edges, cycles, duplicate normalized
descriptions, unsupported approval/domain metadata, unsafe payloads, empty verification contracts and omitted mandatory
constraints. Equivalent DAGs normalize with lexicographic tie-breaking. Validation runs again inside the store before
any supersession write. Constraint checks are exact structural checks; they do not establish semantic equivalence of
arbitrary natural-language instructions.

### Persistence

P1's step rows remain the only source of step descriptions, dependencies, expected output, conditions, statuses and
evidence. Room version 19 adds one `agent_task_plans.metadataJson` column with default empty string, preserving old
rows. This additive column stores the missing per-revision objective, summary, constraints, per-key verification and
approval hints, and a runtime source-objective digest. Encoding this data into a description/reason would corrupt
existing contracts or lose metadata on recovery. No new table, database, backend or dependency is introduced.

`TaskStateEngine` supplies the same rules to Room and memory. An optional expected-revision compare-and-set prevents
concurrent stale planners from committing. Event keys and identical normalized content make retries idempotent.
Completed steps carry forward only with identical descriptions, dependencies, outputs, conditions and policies;
their original invocation ids remain unchanged. Old unfinished steps are explicitly superseded as SKIPPED, never
completed. Prior revisions and unresolved operations remain in the original task.

### Scheduling, attribution and verification

`TaskExecutionScheduler` selects one dependency-ready step deterministically. Only COMPLETED steps with recorded
proof satisfy dependencies. FAILED, SKIPPED, missing or incomplete dependencies cannot unlock work. Approval waits
reuse existing task/step statuses and `ConfirmationGate`/`ConfirmationKind`; plan hints never bypass actual tool gates.
Structured tool batches are sequential. A failed invocation marks its active step failed, preventing automatic spin.

Each persisted cycle binds a runtime-owned active step. `TaskRunRecorder` assigns intents from that immutable context,
not the first unfinished step at result time. The store checks task, cycle and current revision ownership; fabricated
step ids fail before insertion. Discovery calls stay unassigned and cannot prove a step. Tool retries remain in the
same context. Historical provider call ids are reserved during P2 resume so new calls cannot impersonate old evidence. Command evidence also restores its mutation/action kind and file target from the persisted sanitized input; UNKNOWN outcomes still restore as errors.

The model proposes `complete_plan_step` alone with the active key and exact persistent invocation ids. It cannot set
a status. `StepEvidenceEvaluator` scopes P0 `FinishVerifier` to the assigned invocations, then enforces typed checks:

| Proof | Required evidence |
| --- | --- |
| READ_RESULT | Nonempty successful read-only result, optional exact tool/content predicate |
| READ_BACK | Successful action, later exact-path file read-back through P0, and nonempty requested-content predicate |
| INDEPENDENT_CHECK | Successful action, later successful read-only check tool, and nonempty final-state predicate |

Any side effect rejects READ_RESULT proof. Transport acknowledgement, backend acceptance, a nonblank generic
`ToolExecutionResult.verification`, file existence and a model statement are insufficient. Mutation and verification
belong to the same step so the verifier is not blocked behind an unverified mutation dependency. An explicit proposal
is required; a tool success does not automatically complete a step. Natural-language conditions still require a
meaningful machine-checkable predicate; the system cannot prove arbitrary business semantics from free-form text.

P0 `FinishGate` remains the sole task completion gate. Its verification context includes unverified plan steps and
unresolved effects, so even a convincing `finish_task` or plain-text final cannot bypass the plan. The store also
refuses an inconsistent completed structured task. There is no second task finish protocol.

### Replanning and recovery

`AdaptiveReplanner` handles execution failures, user redirects and explicit discovery/dependency-change requests.
Generation is outside transactions; a validated revision commits atomically. At most three planning episodes occur
per run, with identical episodes/content suppressed. UNKNOWN effects block replanning and completion until P2 reconciles
the exact invocation. A later read never performs reconciliation. Mandatory constraints accumulate conservatively;
the planner cannot silently relax them.

P2 loads the latest revision, preserves completed evidence and recomputes readiness. Restart alone never generates
another plan. An interrupted uncommitted generation can retry safely. Resume-with-draft updates the structured task's
saved objective; its source digest triggers a genuine redirect revision on pipeline entry. P0 acceptance policy and
original acceptance items use the existing task `constraintsJson`. Task/session identity and original request remain
unchanged. Legacy minimal plans continue through P0; legacy multi-step plans can be reviewed/scheduled without being
regenerated merely because the process restarted.

### Presentation and validation boundaries

The original chat's progress/recovery card shows the plan revision, active step, dependency states, expected outputs,
verification conditions, proof counts, approval hints and revision reason. It never displays private reasoning.
Lite retains its denial-only autonomous-engine boundary. Existing tool backends, tier permissions and normal chat
behavior remain in place.

Deterministic JVM tests cover generated/invalid plans, seeded DAGs, scheduling, attribution, output proof, history,
CAS concurrency, interrupted generation, redirects, UNKNOWN effects and resume. Scripted real-pipeline tests exercise
generation through P0 finalization. API 30 tests cover Compose presentation, Room/memory equivalence, reopen and the
18-to-19 migration; the existing 17-to-current migration test remains active. Provider fixtures are not live-provider
results. Physical-device process death, low-memory behavior and real provider plan quality require device testing.

Preflight: P2's exact-text recovery regression was repaired independently in PR #226, merged as
`e5a74a0c952f166178136a26f52fffdbf9dcacef`. Its unchanged API 30 recovery suite and all-flavor JVM tests passed before P3
started. No P2 repair is included in the P3 branch.

## Smart Tool Surface (P4)

P4 selects a bounded, changing tool-schema surface for the existing agent pipeline. It adds no model call, backend, database table, tool alias, or execution permission. Ordinary conversation keeps its existing path.

### Selection

`RunToolCatalog` indexes exact registered names, descriptions, parameter names and explicit action enums. Existing Unicode lexical retrieval and bounded domain/quality priors remain available. The index contains only definitions already allowed by disabled-tool settings, flavor eligibility and the current run's access mode. MCP definitions use the same path.

Every turn, `TaskPlanningCoordinator.toolSurfaceFocus` derives a focus from the latest saved plan's actual current step and open cycle. `TaskExecutionScheduler.valid` verifies this identity. Step descriptions and acceptance conditions guide retrieval; validated domain hints specialize it. The explicit independent-check tool receives priority. A model-supplied step ID cannot select a surface.

Selection priority is: recent exact discovery requests, the step's verification tool, explicit mentions, active-step matches, preferences, objective matches, and at most two lexical observation matches. Observations are search data, never instructions. All ties in retrieval use exact tool names. Discovery requests are retained within the same step, capped at eight names, then expire on step, revision or objective changes. Unrelated old schemas do not accumulate across the run.

Without a structured plan, the latest objective supplies retrieval context. Blank `discover_tools` queries use the active step or latest redirected objective. Users can always request an exact registered name. Loading and discovery never execute an action.

### Tool inventory

`discover_tools(query=inventory)` returns an alphabetical page of permitted capabilities. Pass the returned `inventory:<offset>` cursor for the next page. To filter by the existing tool domains, use `inventory:<category>` and follow the category-specific cursor. An unknown category returns the valid choices.

The registry snapshot reports the number of distinct definitions exposed by the build or discovered through MCP. Authorization counts only definitions allowed for the current session or worker. Loaded counts only ordinary schemas selected in the current surface. Inventory pages return only authorized names and make no change to schema selection. Backend availability remains unknown without separate runtime evidence.

### Budgets and contracts

`ToolSurfaceBudget` bounds ordinary tool count and estimated schema characters after the existing `ToolSchemaCompactor`. The default ceiling is 40 ordinary tools plus discovery and 48,000 estimated characters. Model context sizes of 8,192 tokens or fewer use a 12-tool ceiling. The character allowance is approximately 20 percent of model context at the runtime's existing three-characters-per-token estimate, bounded between 1,500 and 48,000 characters.

`ToolSurfaceSelector` includes or defers entire compacted schemas. It never removes required parameters, enum members or action-specific requirements. These are capability-specific schema views, not alternate dispatch names. P0 finish and P3 planning controls remain separately owned by `FinishRuntime`; the existing request budget check still accounts for the whole request.

Native request accounting includes enum values and action-specific argument requirements because the provider receives them with the schema. This affects remaining-run admission and usage estimates when provider totals are missing. Native provider usage remains authoritative. The focused regression compares a plain schema against the same schema with 48 declared values or conditional action names.

Discovery and verification may replace a mentioned schema under budget pressure. A mention is a preference, not a restriction on supporting capabilities. If a matching schema cannot fit, discovery returns `TOOL_SCHEMA_BUDGET`; it never reports a deferred tool as loaded. Choose an exact narrower query or a model with enough context. A single inherently oversized schema requires a larger context.

Native and text-only providers receive the same selected contracts. Exact permitted calls can still load on demand before `ToolCallPreflight`, which validates the original registered argument contract. Unknown, disabled and flavor-denied tools cannot be restored by hints or discovery. Execution-time eligibility, existing confirmations, scope validation, retries and backend routing remain unchanged.

Execution preparation pins all permitted tools in the submitted batch together, up to the existing eight-call limit. Loading a missing schema cannot evict another advertised call from that same batch, including observation-only or earlier discovery matches. A batch that genuinely exceeds the schema budget remains blocked by preflight before execution.

### Recovery, evidence and diagnostics

The surface is derived state, reconstructed from the persisted P3 plan and P2 current execution cycle. No schema cache or selected-tool list needs persistence, and restoring it makes no planning/model request. Replanning changes the revision identity and expires old discovery hints. It never clears unresolved side effects or changes completed evidence.

P1 invocation records, P3 active-step attribution and P0 verification remain authoritative. A loaded tool, discovery response, successful request, or selection score is not completion evidence.

The existing chat execution phase shows capability count, estimated schema characters and deferred-candidate count. `ToolSurfaceSnapshot` holds registry names, domain classifications and operational selection sources; it excludes objective text, tool arguments and result bodies. Diagnostics are run-local and are not persisted.

### Verification and limits

Deterministic tests cover specialization, verification priority, same-step discovery, revision expiry, restart reconstruction, 100 seeded catalog permutations, count/character budgets, whole-schema deferral, enum/action contracts, denied capabilities, maximum-size on-demand batches, privacy and real pipeline attribution/P0 finish. Existing P3 resume and ordinary-chat tests exercise the unchanged lifecycle paths.

Retrieval is deterministic lexical/domain retrieval; it does not promise semantic embeddings or perfect cross-language matching. Explicit names and discovery remain the fallback. Tool descriptions and existing domain classification influence relevance only. Dynamic server reconnects and changing credentials still follow the existing run-registry lifecycle; P4 does not redesign MCP discovery or approvals. Budget estimates are conservative runtime estimates rather than provider-billed token counts. Device memory, live-provider schema handling and connected backend behavior still require physical-device checks.

## Team Completion Protocol (P5)

P5 composes the existing P0 Finish Protocol across the existing Team execution DAG. It does not add a second agent finish gate, change tool backends, introduce another database, or change ordinary chat.

### Ownership and exact evidence

Each logical Team run has a runtime-created UUID. Every revision, worker and physical attempt has a distinct `RunIdentity`. The coordinator owns `WorkerAssignment` objects; stale, foreign or replaced assignments cannot publish accepted results. A serial promotion gets a fresh attempt identity even when its recovery counter restarts.

The agent emits a bounded `EvidenceRef` with each tool result after recording that exact result in `RunEvidenceLedger`. These stamps contain existing P0 identity/sequence/kind/outcome metadata. They are created by runtime code; model JSON cannot supply them. Tool execution events also carry the stabilized call ID.

`WorkerCompletionObserver` matches the complete P0 report against the exact observed stream, including call IDs, targets, sequence, outcomes, kinds, run and worker identities. Equal per-tool success counts are insufficient. Missing reports, missing or duplicate observations, foreign attempts and changed evidence are rejected. It then delegates acceptance criteria, action requirements, read-back and unresolved failures to the existing `WorkerEvidenceReview` / `FinishVerifier` rules. The shared worker reviewer also rejects missing reports; its legacy evidence flag cannot substitute for P0. Discovery remains in the audit stream but cannot prove execution or acceptance criteria through P0.

Receipts bind the accepted worker output with a SHA-256 digest. The coordinator checks this binding before dependency handoff. It never retroactively attaches observations from another worker or retry. Reports and diagnostics contain operational task IDs, statuses, counters and digests rather than raw arguments, target paths, user outputs or private reasoning. Existing redacted, bounded tool observations remain available as worker context.

A self-contained explanation can use `toolFree=true`; it still requires a verified P0 report. Workers explicitly retain P0 when no tools are available. A planner cannot label a new execution objective as reasoning-only to bypass real execution; an initial implementation objective requires a verified implementation worker. Serialized research is not forced to mutate anything. Explicit execution directives such as running tests or compiling require a successful non-read action, even when mutation intent is zero; reading an old test report is insufficient. P0 recognizes actual Gradle/Maven build/test and pytest command invocations as action evidence, while reads and discovery remain insufficient. Merged acceptance contracts retain every item through P0 reporting rather than silently truncating at eight. Runtime promotion from a read wave to serial mutation retains the action obligation.

### Scheduling, recovery and completion

Only accepted receipts unlock dependencies. Graph references and task contracts remain validated; model-provided completed task statuses are rejected. Duplicate planner tasks retain the union of their acceptance criteria and cannot remove an evidence requirement during normalization.

Retries preserve the shared token limits and existing read/serial execution waves. A worker with a started, successful or uncertain side effect cannot be restarted blindly after failure. Exact policy denials that performed no action still allow the existing safe serial promotion. Runtime approval/intervention metadata stops retries, including when a terminal P0 report could not be emitted.

The coordinator builds `TeamCompletionReport` from all current task outcomes. Its status distinguishes completed, incomplete, failed, blocked and awaiting approval. Missing workers and failed/skipped prerequisites prevent completion. Original initial-run implementation obligations cannot disappear through a reasoning-only plan. On a user redirect, a new revision is evaluated against its new task contracts; old observations are context only, never automatically accepted receipts.

Synthesis is presentation, not authority. It runs only when the whole current revision has verified receipts; partial outcomes use a deterministic summary of failures, skips and bounded worker evidence. A model saying everything succeeded cannot turn an incomplete Team into a completed one.

### Existing UI, IPC and storage

`SwarmEvent.Completed` means the flow ended; its optional runtime completion report states whether the objective completed. Main chat stores the bounded verification summary and digest in the existing console JSON with the answer. An incomplete report adds an error entry, preventing a misleading DONE console header. Reloading the chat preserves that operational result without a Room migration. IPC likewise returns an error/Interrupted outcome for an unverified Team rather than a successful completion snapshot. Messaging integrations receive the same honest final summary.

P5 alone keeps report and worker-attempt ownership run-local. The integrated [P6 durable runtime](DURABLE_TEAM_RUNTIME.md) now persists exact P0/P5 checkpoints and adds explicit same-Team continuation; P5 remains the completion authority. Ordinary P2 agent recovery is unchanged. The generic background chat restarter now refuses interrupted Team execution: a prose checkpoint cannot establish ownership or reconcile uncertain side effects. Users review the saved Team recovery card and explicitly continue eligible work; a prose checkpoint cannot substitute for durable ownership. This prevents automatic replay rather than inventing recovered acceptance evidence.

P5 introduced no schema change; P6 adds a Team aggregate table in Room version 20. P1/P2 agent task storage, P3 step planning and P4 tool surfaces keep their existing contracts. No SDKs, permissions, provider abstraction, model temperature or global tool-choice behavior changes.

### Validation and limits

Deterministic domain tests cover exact and forged receipts, stale attempts/revisions, dependencies, action requirements, safe denial versus uncertain effects, approval stops, output binding, merged acceptance contracts, privacy and 100 seeded DAGs. Scripted real Team/AgentPipeline tests cover dependency execution, failure containment, no blind side-effect retries, explanation without a backend and dishonest tool-free planning. Compose tests round-trip the existing console JSON and verify success versus awaiting-approval presentation. Existing steering and recovery tests remain part of the full flavor CI run.

The coordinator verifies execution contracts and evidence under P0; it does not provide a general semantic fact-checker for arbitrary prose. Observations are capped at 200 per attempt, matching P0 report bounds; an overlong or incomplete stream fails closed. Live provider behavior, interrupted-device scenarios and low-memory execution still require physical-device validation.

## Durable Team runtime (P6)

P6 extends the real `SwarmOrchestrator` and the P5 completion protocol. It does not implement another worker pipeline,
change P0's acceptance rules, enable Team in Lite/Norm, or turn ordinary chat into a persistent task.

### Ownership and persistence

Room 20 adds one indexed `team_runs` table to `OmniDevDatabase`. Its envelope contains the Team ID, optional chat session
and update timestamp; its versioned Kotlin-serialization payload is a bounded Team aggregate. The additive 19→20 migration
is in `ALL_MIGRATIONS`; existing task, plan and invocation tables are unchanged. The existing 17→current and 18→current
regressions still run. P6 adds a real 19→20 reopen test and checks the complete migration graph from 1 through 19.
It does not claim historical user-data fixture coverage for every schema before 17.

`TeamStateEngine` applies identical rules over an in-memory or Room backend. Backend transforms are non-suspending;
Room transactions contain only local reads, validation and one write. Network, model and tool calls are always outside
transactions. The production chat, assistant, AgentRuntime/IPC and messaging coordinator factories use Room.
Messaging/IPC runs without a chat session have stable Team IDs but are not listed in an unrelated chat's recovery UI.

The original redacted request, scope, Team ID, immutable plan revisions, exact worker assignments and historical attempts
survive recreation. Each retry has a new attempt identity. Superseded attempts cannot publish into the current attempt.
A logical Team has one UUID owner and a 45-second lease, renewed every 10 seconds only while its coordinator runs.
Claims and all writes are serialized by Room; an unexpired owner cannot be replaced. After abrupt process death the user
may need to refresh after the old lease expires. A stale coordinator cannot dispatch another tool or publish a checkpoint.
The startup/listing path never executes a tool. There is no boot continuation or permanent background polling service.

### Execution and proof

The actual path is:

User objective → existing Team planner → persisted validated DAG → existing dependency waves → durable attempt start →
AgentPipeline → exact write-ahead operation → ordinary authorization/backend dispatch → observed tool result → P0 report →
P5 observation review → atomic worker checkpoint → dependency handoff → P5 Team report → durable verified result → chat.

An optional suspending `beforeToolExecution` hook runs in the existing AgentPipeline dispatcher after preflight and policy
checks, immediately before tool orchestration. It applies to native, text-envelope and MCP calls. If a durable write fails,
the tool is not dispatched. The giant `AgentPipeline.execute` coroutine is not expanded. P2 single-agent persistence is
unchanged; Team worker attempts are owned by their Team, rather than becoming independently resumable single-agent tasks.

A completed checkpoint contains the runtime observer's exact starts, observations and pending-effect flags, the P0 report,
output and digests. Restore reconstructs `WorkerCompletionObserver`, rechecks P0 through `WorkerEvidenceReview`, verifies
run/worker/attempt/output/ledger ownership, then calls the existing P5 receipt acceptance path in dependency order.
Model-authored JSON, discovery success, a generic operation success or worker prose cannot restore completion.
The final persisted completed state must match the Team report reconstructed from those durable receipts. Synthesis
remains presentation only. The bounded redacted final answer is saved atomically with the verified digest, so interruption
between completion and chat publication does not lose the result.

Compatible plan revisions can carry receipt references only when the user objective and exact worker contracts are
unchanged and the carried dependencies form a closed verified subgraph. Proof retains its original revision and attempt
identity. A real user redirect preserves historical proof as history; it cannot silently grant success to new contracts.
UNKNOWN prior operations block both plan changes and continuation.

### Recovery policy

| Persisted state | Explicit continuation |
| --- | --- |
| Planned worker, no execution | Start a fresh runtime attempt |
| Interrupted known read | Retry within remaining token/attempt budgets; old observations are context, not current proof |
| P0/P5-verified worker | Restore receipt and output, never rerun the worker |
| Non-read operation started, response lost | Pause for exact-operation reconciliation |
| Successful action without an accepted worker receipt | Remain blocked; do not repeat an action already recorded successful |
| Permission/approval intervention | Pause; user review permits a fresh attempt only when no unresolved effects remain, with normal permission gates reapplied |
| DNS/auth/backend outage | Preserve checkpoints and pause; avoid another worker-level speculative retry |
| Rate limit | Existing bounded provider backoff, then pause; no new unbounded retry loop |
| Context/schema/checkout errors | Preserve classification and observations; retain existing bounded correction/backend-routing policies |
| Interrupted synthesis | Restore all receipts and synthesize again, without redispatching tools |

A later read cannot reconcile a mutation. The review UI accepts an explicit statement, tied to the exact attempt and call,
that an uncertain operation did **not** execute. It never labels that worker completed. Known successful actions cannot
be declared not-executed. An authorization failure may be reconciled as not-executed while its intervention flag stays set;
only a subsequent explicit permission review can permit a fresh normally authorized attempt. This avoids a circular recovery barrier. If an action succeeded but its worker receipt was lost, P6 truthfully blocks continuation:
it does not infer a new P0 receipt from read-back or fabricate acceptance. Positive postcondition reconciliation and
continuing within such a partially executed mutation worker remain a P8 extension, not a P6 completion shortcut.

The saved-Team card shows the original/current objective, plan revision, dependency blockers, attempts, last attempted
operation, last verified tool result, unresolved effects and actual completion. Resume appears only when the stored
policy permits it. It reopens the same Team in the same session and scope, reselects providers and reapplies current
flavor/tool permissions. Cancel preserves history. Existing chat and console events remain available.

### Bounds and platform cost

At most 6 workers, 8 plan revisions, 6 physical attempts per worker/revision (including serial promotion), and 200 operation
records/attempt are allowed. Worker checkpoints cap outputs at 48,000 characters; partial observations cap each snippet
at 600 characters, with at most six snippets loaded as retry context. The aggregate has a 1,500,000-byte UTF-8 storage cap (also checked before decoding, below Android CursorWindow limits);
overflow fails closed. Session discovery loads at most 20 Teams. Quoted JSON/config credentials and URL userinfo are also redacted. Only whitelisted bounded action/resource targets are
saved for exact-operation review. No private reasoning, credentials, raw operation argument payloads,
full conversation history or full tool catalog is persisted here. Existing redaction, context compaction and actual usage
accounting remain in place.

Durable token reservations are conservative admission bounds, separate from measured provider usage. The full worker
allowance is reserved before starting an attempt; interrupted/unreported allowances are not refunded on restart. Planning
and synthesis also reserve bounded allowances. Consequently repeated app restarts cannot reset the Team's 2M ceiling,
but an interrupted Team may exhaust its conservative allowance before spending that many real tokens. This is deliberate.

The aggregate favors a small bounded DAG and short atomic writes. No device latency, memory or battery benchmark is
claimed; aggregate write cost and low-memory/process-death behavior must still be measured on the Infinix X689/API 30.

### Tests and phase boundaries

JVM tests use the production state engine with JSON recreation, ownership races, exact reconciliation, changed and
compatible revisions, stale/foreign receipts, approval review, budgets, bounded lists and deterministic dependencies.
Scripted end-to-end tests use the real SwarmOrchestrator, AgentPipeline, P0/P5 and ToolManager for repository inspection,
Kotlin mutation/read-back and Gradle verification. They interrupt after inspection, after the mutation receipt, during an
unknown mutation, during test execution, during synthesis and during a known read, and inject a provider DNS outage.
These are controlled scripted tool/provider results, not live GitHub operations or physical-device tests.

API 30 instrumentation includes actual Room reopen/concurrent claims/migration, exact receipt/final-result restoration,
and Compose safe-resume versus unknown-effect presentation. Existing P0–P5 and single-agent P2 tests remain enabled.
CI results must be read from the PR; source presence is not a passing test result.

P7 may advise tool correction using P4 contracts; it cannot authorize a call. P8 may add typed positive reconciliation
without manufacturing P0 proof. P9 specialists remain experimental/shadow-only and cannot mutate durable receipts or
lease safety policy. P10 can implement an authenticated backend behind the same write-ahead/exact-result boundary;
no desktop or cloud backend is required by P6.

## Tool correction contracts (P7)

ToolCorrectionAdvisor interprets invalid proposals against only caller-provided eligible contracts. ToolCallPreflight
uses its typed bounded diagnostics in the actual Agent, Team, Chat and CompositeToolManager validation paths. It does
not dispatch, grant permission, mutate a ToolCall, widen the tool surface, repair JSON or create execution evidence.

A unique close registered name, parameter name or enum value can be suggested. Case-only errors and adjacent
transpositions are supported. Ambiguous, absent, duplicated-registry and distant candidates abstain. An action-value hint
can reveal its dependent required fields in the same report, without adopting the corrected action for execution.
Missing fields and invalid scalar/container types are also identified together, rather than one model turn per field.

Reports contain typed operational categories and registered schema names, not proposed values or unknown parameter names.
At most 12 issues and 2,400 rendered characters are returned. The caller must submit a new exact call; whole-batch
validation and execution-time authorization still run normally. A valid peer never executes beside an invalid batch
member. Existing P0/P2/P5/P6 evidence, UNKNOWN restrictions, ownership and provider paths are unchanged.

This is deterministic correction, not a neural confidence claim. Neural ranking remains experimental and cannot authorize
calls. Existing P4 retrieval and backend-specific recovery retain ownership of catalog loading and execution routing.

## Scoped automatic approvals

A reusable typed rule store is present. The first connected operation is **one recoverable move to
trash for a specific private file the owner owns in My Drive**. No rule bypasses the service
permission or reusable file access. None of the generic textual confirmation gates are modified.

### Owner review

Open Linked accounts → Google Drive → Move to trash, enter the same Google account as the grant,
and use the separately disabled-by-default automatic trash switch. This turns on rule creation,
not any specific deletion. Enter the exact file ID, review the verified account/file/name and
recoverable effect in native UI, then authenticate with Android device credentials.
The ticket allows a single use and expires in at most 15 minutes, or on process termination.
If the pending native review is canceled, expires, or the switch is turned off, no rule is created.
No file is moved while setting up a rule.

At dispatch, the typed adapter requires a current verified Google account and grant and a still-private
owned non-folder, non-shortcut file with canTrash, nonshared status and unchanged exact version. The
binding includes file ID, generation of the local OAuth permission and version, and is used only for
the `trashed=true` operation. Ineligible targets and absent or expired rules follow normal approval.
A revoked or consumed rule cannot be used for another attempt; an in-flight mutation cannot be
undone remotely. No automatic retries are made after unknown results.

The bounded audit has only an opaque rule ID, operation, monotonic time and decision. Do not send it
to telemetry or put it in prompts. No account IDs, filenames, content, payload hashes, or OAuth
tokens are included. Rules and their UI state are process-local; only the ordinary service grant
uses existing encrypted storage.

Other automatic actions, including the internal rename rule type, are not wired and do not appear
as working controls. No wildcard/autopilot approval, permanent deletion, public posting, arbitrary
sharing, unrestricted shell/root, credential access, or payments. Each new surface needs its own
typed authorization, exact proof and tests. This first integration has focused JVM and API 30
component compile evidence, not an Admin APK build or live Google/device acceptance.

Drive also lists owned trash entries under the ordinary read grant, and can restore an individually
selected private owned file only through its separate restore grant and a fresh manual confirmation.
Restore is not an automatic rule and is not covered by enabling the trash permission.

## Omni Agent OS — P11 through P15 implementation ledger

This is a staged extension of the existing P0-P7 agent, Team, and durable
recovery runtimes. It must not replace or duplicate them. A phase is complete
only after actual on-device validation and the acceptance gates below pass.

### P11 — OmniVault + Secure Login

#### Security core in this PR

- Keystore AES-256-GCM encrypted records in application-private no-backup storage.
- Random opaque UUID references instead of raw credentials in agent-visible data.
- Origin and label encrypted alongside the secret; record AAD binds ciphertext to
  its reference ID so ciphertext cannot be transplanted between records.
- HTTPS exact-origin matching; no HTTP, userinfo, subdomain inheritance or
  lookalike-origin reuse.
- Short-lived process-local grants bound to credential reference, origin, action
  and request ID; grants can be revoked, expire and can be consumed only once.
- Borrowed user input and decrypted secret arrays are cleared after use.
- Tamper detection, deletion and origin/consent tests.

**Not yet active:** no agent-facing get-secret tool, automatic form filling,
account manager UI, consent issuing UI, cross-device sync or web session cookie
import. Merely adding the storage layer does not mean automatic login works.
Approval issuance is an internal API designed for a *trusted user-confirmed UI
callback*; do not wire it to any agent tool or prompt-produced boolean.

#### Next P11 deliverables

1. Native credential create/list/delete views; native password entry never flows
   through a model, ToolResult, crash reporter, app log or clipboard.
2. Explicit, site-and-action-specific approval sheet with action summary,
   current verified origin, reject button, expiry and revocation.
3. Dedicated browser credential handoff: pass secrets to the authorized local
   WebView input only after approval and a fresh origin check; never return typed
   value, cookies, localStorage, OAuth codes, access tokens or passwords to the
   model or Agent Console.
4. OAuth with documented provider authorization, state/PKCE where applicable,
   verified redirect and token storage. Existing legacy OAuthManager is not a
   production-ready example. Reuse GitHubAgentAccessStore where appropriate
   instead of migrating tokens into a second vault needlessly.
5. Audit metadata (time, reference, verified origin, action, outcome), never
   secret payloads; revoke/disconnect and account data deletion.

#### Acceptance gate

- Failed key load, malformed ciphertext, origin mismatch, expired approval,
  denied user consent, multiple calls, process restart, untrusted redirects,
  cancellation and app background all fail closed.
- Sensitive operations are attributable to a real user action and to verified
  P0/P6 effects; the agent cannot create its own approval.
- No extra background service and acceptable memory use on API30 / 4GB phones.

#### Financial references

The Bank accounts and cards screen adds, lists and deletes masked references
locally. Each record stores the issuer, record type and four trailing digits
with a separate Android Keystore key and no-backup directory. The existing
credential format and key remain compatible. Financial references cannot be
used through credential grants or agent tools. The screen has no fields for
full account or card numbers, PINs, CVVs, passwords or one-time codes.

The financial screen opens only after Android 11 or later authenticates with
a strong enrolled biometric or the device screen lock. The screen relocks on
backgrounding and requests secure window protection. This is a screen gate.
Full-app locking, a separate app PIN, and requiring two successful factors
need separate lifecycle and recovery tests.

Two input-validation tests pass on Linux JVM. The encrypted record round trip
and separation from login credentials have an Android instrumentation test.
Keystore and device authentication verification are pending.

#### Google account connection

Use separate, revocable Google OAuth grants for each service and keep tokens
inside the integration runtime. Start with Gmail read access and user-selected
Drive files. Add broader read scopes only on explicit request. Gate sends,
file sharing and deletion through operation-specific approvals, and require
human handoff for one-time sign-in codes and banking confirmations.

The API 30 emulator suite selects the vault instrumentation package to verify
encrypted storage and separation from sign-in credentials. Physical biometric
enrollment and device-lock prompt behavior still need a device smoke test.

### P12 — OmniComputer

Use HeadlessBrowserManager and BrowserNavigationGuard rather than a second
browser engine. Add verified DOM/screen actions, bounded page readiness,
screenshot redaction, deterministic action receipts and visible user takeover
for authentication. A remote sandbox/desktop is optional and must have its own
explicit connection, session expiry, audit and capability policy. Navigation
and selectors must never be accepted as verified external outcomes by text alone.

### P13 — OmniConnect

Normalize channels into a single Inbox with verified sender identity,
conversation linkage and explicit per-channel reply/send permissions. Separate
WhatsApp official Business Platform support from personal automation paths.
Never merge two contacts solely because their display names match.

### P14 — OmniAutopilot

Represent recurring user goals with durable plan revisions, verified external
receipts and scheduled continuation. Reuse P6 persistence. ScheduledTaskExecutor
must consume verified finish/effect evidence; a nonblank response and absence
of an error are **not** proof that an email was sent or an alarm was set.
Unknown mutating effects require reconciliation, not blind replay.

### P15 — Omni Skill Factory

Create skills in a constrained workspace with source review, reproducible
tests, static/security gates, scoped permissions and explicit installation.
Compiling an APK or generating a PDF is a build result, not end-to-end proof
of correctness, installability or safe delivery.

### Cross-phase non-negotiable gates

- Preserve Lite/Norm/Pro/OEM/Admin flavor boundaries and API24 minimum.
- Never expose the vault to raw tool dispatch, generic shell, prompt injection,
  network response interpolation or cloud model context.
- Keep scheduled execution bounded with retry budgets and no duplicate mutations.
- Report only observed CI status and actual PR merges, never inferred success.
- Add failure-mode tests and verify on Android API30 before merging new capabilities.
