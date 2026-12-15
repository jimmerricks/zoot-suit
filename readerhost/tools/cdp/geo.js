// Device-px positions of the touch handles (reader touch selection) and of glyph
// PHRASE[IDX] on page index PAGE (PHRASE without spaces: the chars' joined text).
// Assumes the WebView's top at TOP device px (210 on api34 with the action bar).
(() => {
	let v = window._view._view, w = v._iframeWindow, dpr = window.devicePixelRatio;
	let ifr = document.querySelector('iframe').getBoundingClientRect();
	let dev = (x, y) => [Math.round((ifr.left + x) * dpr), Math.round((ifr.top + y) * dpr + (typeof TOP === 'undefined' ? 210 : TOP))];
	let pages = w.PDFViewerApplication.pdfViewer._pages;
	let handles = (v._touchTextSelection ? v._touchTextSelection.getHandles() : []).map(h => {
		let r = pages[h.pageIndex].div.getBoundingClientRect();
		return { which: h.which, page: h.pageIndex, center: dev(r.left + h.center[0], r.top + h.center[1]), tip: dev(r.left + h.tip[0], r.top + h.tip[1]), target: dev(r.left + h.target[0], r.top + h.target[1]) };
	});
	let glyph = null;
	if (typeof PHRASE !== 'undefined') {
		let pv = pages[PAGE], chars = v._pdfPages[PAGE].chars;
		// Joined text offsets differ from char indexes (ligatures): map them
		let text = '', at = [];
		chars.forEach((c, k) => { for (let ch of c.c) { text += ch; at.push(k); } });
		let i = text.indexOf(PHRASE);
		if (i >= 0) {
			let c = chars[at[i + IDX]], vr = pv.viewport.convertToViewportRectangle(c.rect), r = pv.div.getBoundingClientRect();
			glyph = { c: c.c, left: dev(r.left + Math.min(vr[0], vr[2]), r.top + (vr[1] + vr[3]) / 2), center: dev(r.left + (vr[0] + vr[2]) / 2, r.top + (vr[1] + vr[3]) / 2), right: dev(r.left + Math.max(vr[0], vr[2]), r.top + (vr[1] + vr[3]) / 2) };
		}
	}
	return JSON.stringify({ handles, glyph });
})()
