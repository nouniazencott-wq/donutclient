// The loop that turns an idea into a finished mod. It is the same in the
// browser and in Node; what differs is plugged in:
//
//   ask({system, user, onText, signal}) -> {text, truncated}   talks to the model
//   build(project, {onProgress, signal}) -> {ok, errors?, jarName?, skipped?, reason?}   optional compiler
//
// Steps: write -> (finish a cut-off reply) -> check the files -> proofread or
// compile -> send problems back to the model -> repeat a few times -> done.
//
// Progress is reported through onEvent as plain objects, so a terminal, a web
// page and a server stream can all show the same thing.

import { parsePartialReply, parseReply } from './format.js';
import { applyReply, lint, normalizeProject, ShardError } from './project.js';
import { jarName } from './jar.js';
import { continuePrompt, createPrompt, fixPrompt, proofreadPrompt, revisePrompt, systemPromptFor } from './prompt.js';
import { minecraftOf } from './versions.js';

const MAX_CONTINUATIONS = 2;
const MAX_CHECK_ROUNDS = 2;
const MAX_BUILD_ROUNDS = 3;
const MAX_IDEA_LENGTH = 4000;
const PROGRESS_INTERVAL_MS = 140;

// While a reply streams in, tell the listener which files exist so far, the
// last lines of the file being written, and every texture as it is drawn (so a
// page can paint it pixel row by pixel row).
function progressReporter(onEvent, phase) {
  let lastAt = 0;
  const sentTextures = new Map();
  return (text, force = false) => {
    const now = Date.now();
    if (!force && now - lastAt < PROGRESS_INTERVAL_MS) return;
    lastAt = now;
    // Mid-stream, the last line may be half a marker ("@@@ FILE src/ma"); wait for the newline.
    const parsed = parseReply(force ? text : text.slice(0, text.lastIndexOf('\n') + 1));
    const current = parsed.sections.at(-1) ?? null;
    const textures = [];
    for (const file of parsed.files) {
      if (file.kind !== 'texture' || sentTextures.get(file.path) === file.content.length) continue;
      sentTextures.set(file.path, file.content.length);
      textures.push({ path: file.path, content: file.content });
    }
    let tail = '';
    if (!parsed.complete && current?.type === 'FILE') {
      const file = parsed.files.findLast((f) => f.path === current.path);
      tail = file ? file.content.split('\n').slice(-12).join('\n') : '';
    }
    onEvent({ type: 'writing', phase, files: parsed.files.map((f) => f.path), current, textures, tail });
  };
}

async function askModel({ ask, kind, minecraft, user, onEvent, signal, phase }) {
  const report = progressReporter(onEvent, phase);
  const reply = await ask({ system: systemPromptFor(kind, minecraft), user, onText: (text) => report(text), signal });
  if (signal?.aborted) throw new ShardError('cancelled', 'Stopped.');
  report(reply.text, true);
  return reply;
}

function mergeReply(project, reply, onEvent, options) {
  const { parsed, dropped } = reply.truncated ? parsePartialReply(reply.text) : { parsed: parseReply(reply.text), dropped: null };
  if (parsed.decline) throw new ShardError('declined', parsed.decline);
  const merged = applyReply(project, parsed, options);
  for (const warning of merged.warnings) onEvent({ type: 'warning', message: warning });
  return { ...merged, complete: parsed.complete, dropped, sawSections: parsed.sections.length > 0 };
}

/**
 * Run a request to completion.
 * @param {object} options
 * @param {'create'|'revise'} options.mode
 * @param {string} options.request     the idea, or the change wanted
 * @param {object} [options.project]   existing project (revise)
 * @param {boolean} [options.cheats]   build a single-player-only cheat mod
 * @param {boolean} [options.proofread] have the model re-read its work when no compiler is available
 * @param {'instant'|'java'} [options.kind] instant: a described mod that becomes a .jar with no compiler (default);
 *                                         java: a full source project. A change keeps the kind the mod already has.
 * @param {string} [options.minecraft] the Minecraft version an instant mod is built for (see versions.js).
 *                                     A change keeps the version the mod already has.
 */
export async function runShard({ mode, request, project = null, cheats = false, proofread = false, kind = 'instant', minecraft, ask, build = null, onEvent = () => {}, signal }) {
  const text = String(request ?? '').trim();
  if (!text) throw new ShardError('empty', mode === 'revise' ? 'Say what you want to change.' : 'Describe the mod you want.');
  if (text.length > MAX_IDEA_LENGTH) throw new ShardError('too_long', `Keep it under ${MAX_IDEA_LENGTH} characters.`);
  if (mode === 'revise' && !project) throw new ShardError('no_project', 'There is no mod to change yet.');

  const cheatMode = Boolean(cheats || project?.cheats);
  const base = mode === 'revise' ? { ...normalizeProject(project), cheats: cheatMode } : null;
  const modKind = base ? base.kind : kind === 'java' ? 'java' : 'instant';
  const instant = modKind === 'instant';
  const version = minecraftOf(base ?? { kind: modKind, minecraft });
  const mergeOptions = { cheats: cheatMode, kind: modKind, minecraft: version };
  // An instant mod needs no compiler and no proofreading: its description is checked completely.
  if (instant) build = null;

  // 1. Write
  onEvent({ type: 'step', step: 'write', message: mode === 'revise' ? 'Reworking the mod' : 'Designing and writing the mod' });
  let reply = await askModel({
    ask,
    kind: modKind,
    minecraft: version,
    user: mode === 'revise' ? revisePrompt(base, text) : createPrompt(text, { cheats: cheatMode }),
    onEvent,
    signal,
    phase: 'write',
  });
  let merged = mergeReply(base, reply, onEvent, mergeOptions);
  if (!merged.sawSections || merged.project.files.length === 0) {
    throw new ShardError('bad_reply', 'Shard AI answered, but not with a mod. Try again, or word the idea differently.');
  }
  let current = merged.project;

  // 2. Finish a reply that hit the length limit
  for (let round = 0; reply.truncated && !merged.complete && round < MAX_CONTINUATIONS; round++) {
    onEvent({ type: 'step', step: 'write', message: 'Big mod: writing the rest of the files' });
    reply = await askModel({ ask, kind: modKind, minecraft: version, user: continuePrompt(text, current, merged.dropped), onEvent, signal, phase: 'write' });
    merged = mergeReply(current, reply, onEvent, mergeOptions);
    current = merged.project;
  }

  const send = async (user, phase) => {
    const fixReply = await askModel({ ask, kind: modKind, minecraft: version, user, onEvent, signal, phase });
    const fixed = mergeReply(current, fixReply, onEvent, mergeOptions);
    current = fixed.project;
    return fixed.changed.length > 0;
  };

  const stopIfForbidden = (report) => {
    if (report.safety.length) {
      throw new ShardError('unsafe', `Shard AI stopped: the mod it wrote ${report.safety[0]}, which Shard AI mods are not allowed to do.`);
    }
    if (report.needsCheatMode) {
      throw new ShardError('needs_cheats', 'That is a cheat. Switch on "Single-player cheats" and Shard AI will build it as a single-player-only mod.');
    }
  };

  // 3. Check the files (no compiler needed)
  const checkAndFix = async () => {
    let report = lint(current);
    for (let round = 0; (report.errors.length || report.safety.length) && !report.needsCheatMode && round < MAX_CHECK_ROUNDS; round++) {
      const problems = [...report.safety.map((s) => `Not allowed: ${s}. Remove it.`), ...report.errors];
      onEvent({ type: 'step', step: 'check', message: `Fixing ${problems.length} problem${problems.length === 1 ? '' : 's'} found by the file check`, problems });
      if (!(await send(fixPrompt(current, problems.map((p) => `- ${p}`).join('\n'), 'check'), 'fix'))) break;
      report = lint(current);
    }
    stopIfForbidden(report);
    return report;
  };
  onEvent({ type: 'step', step: 'check', message: 'Checking every file' });
  let report = await checkAndFix();

  // 4a. No compiler here: have the model proofread its own work once.
  if (proofread && !build && !instant) {
    onEvent({ type: 'step', step: 'proofread', message: 'Proofreading the code against the Minecraft reference' });
    if (await send(proofreadPrompt(current), 'proofread')) report = await checkAndFix();
  }
  onEvent({ type: 'checked', problems: report.errors });

  // 4b. Compile, and let the model read the errors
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
      if (!(await send(fixPrompt(current, buildResult.errors, 'compiler'), 'fix'))) break;
      stopIfForbidden(lint(current));
    }
  }

  const result = {
    project: current,
    checks: lint(current).errors,
    build: instant
      ? { ok: report.errors.length === 0, instant: true, skipped: false, reason: null, errors: report.errors.length ? report.errors.join('\n') : null, jarName: jarName(current) }
      : buildResult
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
