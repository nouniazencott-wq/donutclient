// The toolchain Shard AI builds for. Everything in core/knowledge.js was
// checked against exactly these versions (compiled and booted on a test
// server), so bump them together and re-verify the knowledge pack when you do.
// Current numbers: https://fabricmc.net/develop

export const TARGET = Object.freeze({
  minecraft: '26.3',
  loader: '0.20.1',
  fabricApi: '0.167.0+26.3',
  loom: '1.19.4',
  gradle: '9.9.2',
  java: 25,
});
