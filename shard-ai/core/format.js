// The reply format Shard AI's model writes, and its parser.
//
// A reply is plain text split into sections by marker lines:
//
//   @@@ MOD                      id / name / description (key: value lines)
//   @@@ FILE <path>              a text file, verbatim until the next marker
//   @@@ TEXTURE <path>.png       pixel art as a palette + character grid
//   @@@ DELETE <path>            remove a file (used when revising a mod)
//   @@@ NOTES                    plain-language notes for the player
//   @@@ DECLINE                  the model will not build this; reason follows
//   @@@ END                      end of reply
//
// Why not JSON: mods are mostly Java source, and source inside JSON strings
// means escaping every quote and newline. Marker sections need no escaping,
// can be shown file-by-file while the reply is still streaming, and a reply
// that gets cut off still yields every file completed so far.

const MARKER = /^@@@[ \t]*(MOD|FILE|TEXTURE|DELETE|NOTES|DECLINE|END)\b[ \t]*(.*)$/;

function stripFence(lines) {
  // Models sometimes wrap a file body in ``` fences out of habit.
  let start = 0;
  let end = lines.length;
  while (start < end && lines[start].trim() === '') start++;
  while (end > start && lines[end - 1].trim() === '') end--;
  if (end - start >= 2 && /^```[\w-]*$/.test(lines[start].trim()) && lines[end - 1].trim() === '```') {
    return lines.slice(start + 1, end - 1);
  }
  return lines.slice(start, end);
}

function body(lines) {
  const cleaned = stripFence(lines);
  return cleaned.length ? cleaned.join('\n') + '\n' : '';
}

/**
 * Parse a (possibly partial) model reply.
 * @returns {{
 *   meta: {id?: string, name?: string, description?: string},
 *   files: {path: string, kind: 'text'|'texture', content: string}[],
 *   deletes: string[], notes: string, decline: string|null,
 *   complete: boolean, sections: {type: string, path: string}[]
 * }}
 */
export function parseReply(text) {
  const result = { meta: {}, files: [], deletes: [], notes: '', decline: null, complete: false, sections: [] };
  const lines = String(text).replace(/\r\n?/g, '\n').split('\n');

  let current = null;
  const close = () => {
    if (!current) return;
    const { type, arg, lines: content } = current;
    if (type === 'MOD') {
      for (const line of content) {
        const match = /^\s*([a-z_]+)\s*:\s*(.*?)\s*$/i.exec(line);
        if (match) result.meta[match[1].toLowerCase()] = match[2];
      }
    } else if (type === 'FILE' && arg) {
      result.files.push({ path: arg, kind: 'text', content: body(content) });
    } else if (type === 'TEXTURE' && arg) {
      result.files.push({ path: arg, kind: 'texture', content: body(content) });
    } else if (type === 'NOTES') {
      result.notes = body(content).trim();
    } else if (type === 'DECLINE') {
      result.decline = body(content).trim() || 'Shard AI declined to build this.';
    }
    current = null;
  };

  for (const line of lines) {
    const match = MARKER.exec(line);
    if (!match) {
      if (current) current.lines.push(line);
      continue;
    }
    close();
    const type = match[1];
    const arg = match[2].trim().replace(/^["'`]|["'`]$/g, '');
    if (type === 'END') {
      result.complete = true;
      break;
    }
    if (type === 'DELETE') {
      if (arg) result.deletes.push(arg);
      result.sections.push({ type, path: arg });
      continue;
    }
    current = { type, arg, lines: [] };
    result.sections.push({ type, path: arg });
  }
  close();
  return result;
}

/**
 * Like parseReply, but for a reply that was cut off mid-way: the section that
 * was being written when it stopped is dropped, because half a Java file is
 * worse than no file. Returns the parsed result plus the dropped path.
 */
export function parsePartialReply(text) {
  const parsed = parseReply(text);
  if (parsed.complete) return { parsed, dropped: null };
  const last = parsed.sections[parsed.sections.length - 1];
  let dropped = null;
  if (last && (last.type === 'FILE' || last.type === 'TEXTURE')) {
    const index = parsed.files.map((f) => f.path).lastIndexOf(last.path);
    if (index >= 0) {
      parsed.files.splice(index, 1);
      dropped = last.path;
    }
  } else if (last && last.type === 'NOTES') {
    parsed.notes = '';
  }
  return { parsed, dropped };
}

/** Cheap progress view of a reply that is still streaming. */
export function scanProgress(text) {
  const sections = [];
  let complete = false;
  for (const line of String(text).split('\n')) {
    const match = MARKER.exec(line.replace(/\r$/, ''));
    if (!match) continue;
    if (match[1] === 'END') {
      complete = true;
      break;
    }
    sections.push({ type: match[1], path: match[2].trim() });
  }
  return { sections, complete };
}

/** Write a project back out in reply format (sent to the model when revising or fixing). */
export function serializeProject(project) {
  const out = ['@@@ MOD', `id: ${project.id}`, `name: ${project.name}`, `description: ${project.description ?? ''}`];
  for (const file of project.files) {
    out.push(`@@@ ${file.kind === 'texture' ? 'TEXTURE' : 'FILE'} ${file.path}`);
    out.push(file.content.replace(/\n$/, ''));
  }
  out.push('@@@ END');
  return out.join('\n');
}
