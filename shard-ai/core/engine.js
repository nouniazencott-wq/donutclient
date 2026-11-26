// The loop that turns an idea into a finished mod. It is the same in the
// browser and in Node; what differs is plugged in:
//
//   ask({system, user, onText, signal}) -> {text, truncated}   talks to the model
//   build(project, {onProgress, signal}) -> {ok, errors?, jarName?, skipped?, reason?}   optional compiler
//
// Steps: write -> (finish a cut-off reply) -> check the files -> compile ->
// send problems back to the model -> repeat a few times -> done.
//
// Progress is reported through onEvent as plain objects, so a terminal, a web
// page and a server stream can all show the same thing.

import { parsePartialReply, parseReply, scanProgress } from './format.js';
import { applyReply, lint, ShardError } from './project.js';
import { continuePrompt, createPrompt, fixPrompt, revisePrompt, SYSTEM_PROMPT } from './prompt.js';

const MAX_CONTINUATIONS = 2;
const MAX_CHECK_ROUNDS = 2;
const MAX_BUILD_ROUNDS = 3;
const MAX_IDEA_LENGTH = 4000;

function progressReporter(onEvent, phase) {
  let lastCount = -1;
  return (text) => {
    const { sections } = scanProgress(text);
    if (sections.length === lastCount) return;
    lastCount = sections.length;
    const files = sections.filter((s) => s.type === 'FILE' || s.type === 'TEXTURE').map((s) => s.path);
    onEvent({ type: 'writing', phase, files, current: sections.at(-1) ?? null });
  };
}

async function askModel({ ask, user, onEvent, signal, phase }) {
  const reply = await ask({ system: SYSTEM_PROMPT, user, onText: progressReporter(onEvent, phase), signal });
  if (signal?.aborted) throw new ShardError('cancelled', 'Stopped.');
  return reply;
}

function mergeReply(project, reply, onEvent) {
  const { parsed, dropped } = reply.truncated ? parsePartialReply(reply.text) : { parsed: parseReply(reply.text), dropped: null };
  if (parsed.decline) throw new ShardError('declined', parsed.decline);
  const merged = applyReply(project, parsed);
  for (const warning of merged.warnings) onEvent({ type: 'warning', message: warning });
  return { ...merged, complete: parsed.complete, dropped, sawSections: parsed.sections.length > 0 };
}

/**
 * Run a request to completion.
 * @param {object} options
 * @param {'create'|'revise'} options.mode
 * @param {string} options.request   the idea, or the change wanted
 * @param {object} [options.project] existing project (revise)
 */
export async function runShard({ mode, request, project = null, ask, build = null, onEvent = () => {}, signal }) {
  const text = String(request ?? '').trim();
  if (!text) throw new ShardError('empty', mode === 'revise' ? 'Say what you want to change.' : 'Describe the mod you want.');
  if (text.length > MAX_IDEA_LENGTH) throw new ShardError('too_long', `Keep it under ${MAX_IDEA_LENGTH} characters.`);
  if (mode === 'revise' && !project) throw new ShardError('no_project', 'There is no mod to change yet.');

  // 1. Write
  onEvent({ type: 'step', step: 'write', message: mode === 'revise' ? 'Reworking the mod' : 'Designing and writing the mod' });
  let reply = await askModel({
    ask,
    user: mode === 'revise' ? revisePrompt(project, text) : createPrompt(text),
    onEvent,
    signal,
    phase: 'write',
  });
  let merged = mergeReply(mode === 'revise' ? project : null, reply, onEvent);
  if (!merged.sawSections || merged.project.files.length === 0) {
    throw new ShardError('bad_reply', 'Shard AI answered, but not with a mod. Try again, or word the idea differently.');
  }
  let current = merged.project;

  // 2. Finish a reply that hit the length limit
  for (let round = 0; reply.truncated && !merged.complete && round < MAX_CONTINUATIONS; round++) {
    onEvent({ type: 'step', step: 'write', message: 'Big mod: writing the rest of the files' });
    reply = await askModel({ ask, user: continuePrompt(text, current, merged.dropped), onEvent, signal, phase: 'write' });
    merged = mergeReply(current, reply, onEvent);
    current = merged.project;
  }

  const fix = async (problems, source) => {
    const fixReply = await askModel({ ask, user: fixPrompt(current, problems, source), onEvent, signal, phase: 'fix' });
    const fixed = mergeReply(current, fixReply, onEvent);
    current = fixed.project;
    return fixed.changed.length > 0;
  };

  const refuseIfUnsafe = (report) => {
    if (report.safety.length) {
      throw new ShardError('unsafe', `Shard AI stopped: the mod it wrote ${report.safety[0]}, which Shard AI mods are not allowed to do.`);
    }
  };

  // 3. Check the files (no compiler needed)
  let report = lint(current);
  for (let round = 0; (report.errors.length || report.safety.length) && round < MAX_CHECK_ROUNDS; round++) {
    const problems = [...report.safety.map((s) => `Not allowed: ${s}. Remove it.`), ...report.errors];
    onEvent({ type: 'step', step: 'check', message: `Fixing ${problems.length} problem${problems.length === 1 ? '' : 's'} found by the file check`, problems });
    if (!(await fix(problems.map((p) => `- ${p}`).join('\n'), 'check'))) break;
    report = lint(current);
  }
  refuseIfUnsafe(report);
  onEvent({ type: 'checked', problems: report.errors });

  // 4. Compile, and let the model read the errors
  let buildResult = null;
  if (build) {
    for (let round = 0; ; round++) {
      onEvent({ type: 'step', step: 'build', message: round === 0 ? 'Compiling the mod' : `Compiling again (fix ${round})` });
      buildResult = await build(current, {
        signal,
        onProgress: (message) => onEvent({ type: 'build_progress', message }),
      });
      if (signal?.aborted) throw new ShardError('cancelled', 'Stopped.');
      if (buildResult.ok || buildResult.skipped || round >= MAX_BUILD_ROUNDS) break;
      onEvent({ type: 'step', step: 'fix', message: 'Compiler found errors: fixing them', problems: [buildResult.errors] });
      if (!(await fix(buildResult.errors, 'compiler'))) break;
      refuseIfUnsafe(lint(current));
    }
  }

  const result = {
    project: current,
    checks: lint(current).errors,
    build: buildResult
      ? {
          ok: Boolean(buildResult.ok),
          skipped: Boolean(buildResult.skipped),
          reason: buildResult.reason ?? null,
          errors: buildResult.ok ? null : (buildResult.errors ?? null),
          jarName: buildResult.jarName ?? null,
        }
      : null,
  };
  onEvent({ type: 'done', ...result });
  return result;
}

export { ShardError };
