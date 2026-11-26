// The Minecraft versions Shard AI builds for, newest first, with the toolchain
// that goes with each. Current numbers: https://fabricmc.net/develop
//
// Instant mods (the .jar made in the page) work for every version listed: the
// engine in engine/ is compiled once per version and the resource templates in
// core/definition.js know each version's file formats.
//
// Java source mode is different. Everything in core/knowledge.js was checked
// against JAVA_MINECRAFT only (compiled and booted on a test server), so Java
// source projects are always written for that version.

export const TARGETS = Object.freeze({
  '26.3': Object.freeze({ minecraft: '26.3', loader: '0.20.1', fabricApi: '0.167.0+26.3', loom: '1.19.4', gradle: '9.9.2', java: 25 }),
  '26.2': Object.freeze({ minecraft: '26.2', loader: '0.20.1', fabricApi: '0.161.0+26.2', loom: '1.19.4', gradle: '9.9.2', java: 25 }),
});

export const MINECRAFT_VERSIONS = Object.freeze(Object.keys(TARGETS));
export const DEFAULT_MINECRAFT = '26.3';
export const JAVA_MINECRAFT = '26.3';

/** The newest target: used where the answer does not depend on the mod (which JDK, which Gradle). */
export const TARGET = TARGETS[DEFAULT_MINECRAFT];

/** The one target Java source projects are written for. */
export const JAVA_TARGET = TARGETS[JAVA_MINECRAFT];

/** A version Shard AI builds for; anything else becomes the default. */
export function normalizeMinecraft(value) {
  const version = String(value ?? '').trim();
  return Object.hasOwn(TARGETS, version) ? version : DEFAULT_MINECRAFT;
}

/** The Minecraft version a project is built for. Java source projects have only one. */
export function minecraftOf(project) {
  return project?.kind === 'instant' ? normalizeMinecraft(project.minecraft) : JAVA_MINECRAFT;
}

/** The toolchain of a project (or of a version string). */
export function targetFor(projectOrVersion) {
  return TARGETS[typeof projectOrVersion === 'string' ? normalizeMinecraft(projectOrVersion) : minecraftOf(projectOrVersion)];
}
