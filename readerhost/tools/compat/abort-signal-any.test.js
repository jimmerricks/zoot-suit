// AbortSignal.any polyfill (readerhost/scripts/readerhost-compat.js): aborts as the spec says, and leaves
// no listeners on a long-lived source once its results are collected. From the parent
// directory: docker run --rm -v $PWD/zoot-suit:/r:ro -w /r/readerhost/tools/compat node:22-bookworm \
//   node --expose-gc abort-signal-any.test.js
delete AbortSignal.any;
require('../../scripts/readerhost-compat.js');
const assert = require('assert');
(async () => {
  // aborts with the first source's reason, listeners removed from the others
  const a = new AbortController(), b = new AbortController();
  const s = AbortSignal.any([a.signal, b.signal]);
  let fired = 0; s.addEventListener('abort', () => fired++);
  a.abort('why');
  assert.strictEqual(s.aborted, true); assert.strictEqual(s.reason, 'why'); assert.strictEqual(fired, 1);
  b.abort('later'); assert.strictEqual(s.reason, 'why');
  // already aborted source
  const c = new AbortController(); c.abort('pre');
  assert.strictEqual(AbortSignal.any([c.signal, b.signal]).reason, 'pre');
  // a result kept alive aborts after gc
  const long = new AbortController();
  const kept = AbortSignal.any([long.signal]);
  // many dropped results: listeners on the long-lived source are cleaned after gc
  const counter = { n: 0 };
  const add = long.signal.addEventListener.bind(long.signal), rem = long.signal.removeEventListener.bind(long.signal);
  long.signal.addEventListener = (...x) => { counter.n++; return add(...x); };
  long.signal.removeEventListener = (...x) => { counter.n--; return rem(...x); };
  for (let i = 0; i < 1000; i++) AbortSignal.any([long.signal]);
  assert.strictEqual(counter.n, 1000);
  for (let i = 0; i < 10; i++) { global.gc(); await new Promise(r => setTimeout(r, 20)); }
  console.log('listeners left after gc:', counter.n);
  assert.ok(counter.n < 50);
  long.abort('end');
  assert.strictEqual(kept.reason, 'end');
  console.log('ok');
})().catch(e => { console.error(e); process.exit(1); });
