// The reader's polyfills, prepended to the reader's scripts (view.js, pdf.mjs, pdf.worker.mjs,
// viewer.mjs) by install-reader.sh, after zotero/reader's own pdfjs/compatibility.js.
// The floor is the Galaxy Tab S2's last WebView, Chrome 119 (Android 7 gets nothing
// newer); the emulators' WebViews are older still (API 34: 113). Each one below is used
// unguarded by the reader or pdf.js and arrived in Chrome after 113 (version noted).
// Only defined when missing, so newer WebViews use their own.
(() => {
	const define = (object, name, value) => {
		if (object && !(name in object)) {
			Object.defineProperty(object, name, { configurable: true, writable: true, value });
		}
	};

	// Chrome 119
	define(Promise, 'withResolvers', function withResolvers() {
		let resolve, reject;
		const promise = new this((res, rej) => {
			resolve = res;
			reject = rej;
		});
		return { promise, resolve, reject };
	});

	// Chrome 116: pdf.js ties its loading tasks' signals together
	if (typeof AbortSignal !== 'undefined') {
		// The listeners on the sources go once the result aborts or is collected: a
		// long-lived source (one per document) otherwise kept one per call, each holding
		// its result alive. They reach the result's controller only through a weak
		// reference to the result (the controller holds its signal, so a listener holding
		// the controller would keep the result from ever being collected)
		const controllers = new WeakMap();
		const weak = typeof WeakRef !== 'undefined' && typeof FinalizationRegistry !== 'undefined';
		const registry = weak ? new FinalizationRegistry(cleanup => cleanup()) : null;
		// Outside any(), so no closure here shares a scope with the result: V8 keeps one
		// context per scope, and a closure holding it would hold the result too
		const listen = (signals, ref) => {
			const listeners = [];
			const cleanup = () => {
				for (const [signal, listener] of listeners) signal.removeEventListener('abort', listener);
				listeners.length = 0;
			};
			for (const signal of signals) {
				const listener = () => {
					cleanup();
					const result = ref.deref();
					const controller = result && controllers.get(result);
					if (controller) controller.abort(signal.reason);
				};
				signal.addEventListener('abort', listener);
				listeners.push([signal, listener]);
			}
			return cleanup;
		};
		const strongRef = (result) => ({ deref: () => result });
		define(AbortSignal, 'any', function any(signals) {
			signals = Array.from(signals);
			const controller = new AbortController();
			const result = controller.signal;
			for (const signal of signals) {
				if (signal.aborted) {
					controller.abort(signal.reason);
					return result;
				}
			}
			controllers.set(result, controller);
			const cleanup = listen(signals, weak ? new WeakRef(result) : strongRef(result));
			if (registry) registry.register(result, cleanup);
			return result;
		});
	}

	// Chrome 114
	// (a copy: the original can't be detached, so it stays usable but costs memory)
	if (typeof ArrayBuffer !== 'undefined') {
		const transfer = function transfer(length = this.byteLength) {
			const copy = new ArrayBuffer(length);
			new Uint8Array(copy).set(new Uint8Array(this, 0, Math.min(length, this.byteLength)));
			return copy;
		};
		define(ArrayBuffer.prototype, 'transfer', transfer);
		define(ArrayBuffer.prototype, 'transferToFixedLength', transfer);
	}

	// Chrome 132: pdf.js fetches its cmaps, fonts and wasm with response.bytes()
	const bytes = async function bytes() {
		return new Uint8Array(await this.arrayBuffer());
	};
	if (typeof Response !== 'undefined') define(Response.prototype, 'bytes', bytes);
	if (typeof Request !== 'undefined') define(Request.prototype, 'bytes', bytes);
	if (typeof Blob !== 'undefined') define(Blob.prototype, 'bytes', bytes);

	// Chrome 140: base64 on Uint8Array (fonts, signatures, attachments)
	const alphabet = options => (options && options.alphabet === 'base64url' ? 'base64url' : 'base64');
	define(Uint8Array, 'fromBase64', function fromBase64(string, options) {
		let s = String(string).replace(/[\t\n\f\r ]/g, '');
		if (alphabet(options) === 'base64url') s = s.replace(/-/g, '+').replace(/_/g, '/');
		const binary = atob(s);
		const out = new Uint8Array(binary.length);
		for (let i = 0; i < binary.length; i++) out[i] = binary.charCodeAt(i);
		return out;
	});
	define(Uint8Array.prototype, 'toBase64', function toBase64(options) {
		let binary = '';
		for (let i = 0; i < this.length; i += 0x8000) {
			binary += String.fromCharCode.apply(null, this.subarray(i, i + 0x8000));
		}
		let s = btoa(binary);
		if (alphabet(options) === 'base64url') s = s.replace(/\+/g, '-').replace(/\//g, '_');
		if (options && options.omitPadding) s = s.replace(/=+$/, '');
		return s;
	});
	define(Uint8Array, 'fromHex', function fromHex(string) {
		const s = String(string);
		if (s.length % 2 || /[^0-9a-fA-F]/.test(s)) throw new SyntaxError('Invalid hex string');
		const out = new Uint8Array(s.length / 2);
		for (let i = 0; i < out.length; i++) out[i] = parseInt(s.substr(i * 2, 2), 16);
		return out;
	});

	// Chrome 122: Set methods (pdf.js: named destinations, alt-text telemetry)
	const keys = other => (typeof other.keys === 'function' ? other.keys() : other);
	define(Set.prototype, 'union', function union(other) {
		const out = new Set(this);
		for (const v of keys(other)) out.add(v);
		return out;
	});
	define(Set.prototype, 'intersection', function intersection(other) {
		const out = new Set();
		for (const v of this) if (other.has(v)) out.add(v);
		return out;
	});
	define(Set.prototype, 'difference', function difference(other) {
		const out = new Set();
		for (const v of this) if (!other.has(v)) out.add(v);
		return out;
	});
	define(Set.prototype, 'symmetricDifference', function symmetricDifference(other) {
		const out = new Set(this);
		for (const v of keys(other)) {
			if (this.has(v)) out.delete(v);
			else out.add(v);
		}
		return out;
	});
	define(Set.prototype, 'isSubsetOf', function isSubsetOf(other) {
		for (const v of this) if (!other.has(v)) return false;
		return true;
	});
	define(Set.prototype, 'isSupersetOf', function isSupersetOf(other) {
		for (const v of keys(other)) if (!this.has(v)) return false;
		return true;
	});
	define(Set.prototype, 'isDisjointFrom', function isDisjointFrom(other) {
		for (const v of this) if (other.has(v)) return false;
		return true;
	});

	// Chrome 136: pdf.js's find bar builds its search patterns with it. As the spec:
	// syntax characters get a backslash, other punctuators, white space and a leading
	// letter or digit a hex escape, so the result is valid with the u and v flags too.
	define(RegExp, 'escape', function escape(string) {
		const hex = c => {
			const code = c.charCodeAt(0);
			return code < 0x100 ? '\\x' + code.toString(16).padStart(2, '0') : '\\u' + code.toString(16).padStart(4, '0');
		};
		return String(string).replace(/[\s\S]/g, (c, i) => {
			if (i === 0 && /[0-9A-Za-z]/.test(c)) return hex(c);
			if ('^$\\.*+?()[]{}|/'.includes(c)) return '\\' + c;
			if (',-=<>#&!%:;@~\'`"'.includes(c) || /\s/.test(c)) return hex(c);
			return c;
		});
	});
})();
