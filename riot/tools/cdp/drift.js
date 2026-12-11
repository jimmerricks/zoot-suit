// Compares the text layer's per-character positions (what native selection and its
// handles use) with the reader's glyph boxes (what the highlight is drawn from), on the
// pages currently rendered. Offsets in CSS px, relative to each page div.
(async () => {
	let v = window._view._view;
	let win = v._iframeWindow;
	let app = win.PDFViewerApplication;
	let out = { pages: [] };
	for (let pv of app.pdfViewer._pages) {
		let tl = pv.div.querySelector('.textLayer');
		if (!tl || !tl.querySelector('span')) continue;
		let pageIndex = pv.id - 1;
		await v._ensureBasicPageData(pageIndex);
		let chars = v._pdfPages[pageIndex]?.chars;
		if (!chars) continue;
		let base = pv.div.getBoundingClientRect();
		let vp = pv.viewport;
		// reader glyphs, non-space, in reading order, as viewport rects
		let glyphs = chars.filter(c => c.c.trim()).map(c => {
			let r = vp.convertToViewportRectangle(c.rect);
			return { c: c.c, x1: Math.min(r[0], r[2]), x2: Math.max(r[0], r[2]), y1: Math.min(r[1], r[3]), y2: Math.max(r[1], r[3]) };
		});
		// DOM characters, non-space, with their client rects
		let dom = [];
		let doc = win.document;
		let walker = doc.createTreeWalker(tl, win.NodeFilter.SHOW_TEXT);
		let node;
		while ((node = walker.nextNode())) {
			let span = node.parentElement;
			for (let i = 0; i < node.nodeValue.length; i++) {
				let ch = node.nodeValue[i];
				if (!ch.trim()) continue;
				let range = doc.createRange();
				range.setStart(node, i);
				range.setEnd(node, i + 1);
				let r = range.getBoundingClientRect();
				dom.push({ c: ch, span, i, n: node.nodeValue.length, x1: r.left - base.left, x2: r.right - base.left, y1: r.top - base.top, y2: r.bottom - base.top });
			}
		}
		// align: walk both sequences, match equal characters, allow small skips
		let gi = 0, pairs = [];
		for (let d of dom) {
			let k = gi;
			while (k < glyphs.length && k < gi + 6 && glyphs[k].c !== d.c) k++;
			if (k < glyphs.length && glyphs[k].c === d.c) { pairs.push([d, glyphs[k]]); gi = k + 1; }
		}
		let dx = pairs.map(([d, g]) => {
			let h = g.y2 - g.y1;
			return { c: d.c, dx: (d.x1 + d.x2) / 2 - (g.x1 + g.x2) / 2, h, pos: d.n > 1 ? d.i / (d.n - 1) : 0, spanLen: d.n };
		});
		let abs = dx.map(x => Math.abs(x.dx)).sort((a, b) => a - b);
		let q = p => abs[Math.min(abs.length - 1, Math.floor(p * abs.length))];
		let rel = dx.map(x => Math.abs(x.dx) / x.h).sort((a, b) => a - b);
		let qr = p => rel[Math.min(rel.length - 1, Math.floor(p * rel.length))];
		// drift by position within the span: ends vs middle
		let bucket = (lo, hi) => {
			let s = dx.filter(x => x.spanLen > 20 && x.pos >= lo && x.pos < hi).map(x => Math.abs(x.dx));
			return s.length ? +(s.reduce((a, b) => a + b, 0) / s.length).toFixed(2) : null;
		};
		let worst = dx.slice().sort((a, b) => Math.abs(b.dx) - Math.abs(a.dx)).slice(0, 5)
			.map(x => `${x.c} ${x.dx.toFixed(1)}px (line h ${x.h.toFixed(1)}, pos ${x.pos.toFixed(2)} in ${x.spanLen})`);
		if (pageIndex===2) { let bySpan=new Map(); for (let k=0;k<pairs.length;k++){let [d]=pairs[k]; let e=Math.abs(dx[k].dx); let o=bySpan.get(d.span)||{t:d.span.textContent,max:0,top:d.y1}; o.max=Math.max(o.max,e); bySpan.set(d.span,o);} out.spansTop=[...bySpan.values()].sort((a,b)=>b.max-a.max).slice(0,8).map(o=>[o.max.toFixed(1),Math.round(o.top),o.t]); }
		out.pages.push({
			page: pageIndex + 1, scale: +vp.scale.toFixed(3), domChars: dom.length, glyphs: glyphs.length, matched: pairs.length,
			spans: tl.querySelectorAll('span').length,
			absDx_px: { p50: +q(.5).toFixed(2), p90: +q(.9).toFixed(2), p99: +q(.99).toFixed(2), max: +q(1).toFixed(2) },
			dx_over_lineHeight: { p50: +qr(.5).toFixed(3), p90: +qr(.9).toFixed(3), max: +qr(1).toFixed(3) },
			meanAbsDx_by_posInSpan: { '0-10%': bucket(0, .1), '10-45%': bucket(.1, .45), '45-55%': bucket(.45, .55), '55-90%': bucket(.55, .9), '90-100%': bucket(.9, 1.01) },
			worst
		});
	}
	out.fontFamilies = [...new Set([...win.document.querySelectorAll('.textLayer span')].slice(0, 400).map(s => s.style.fontFamily))].slice(0, 8);
	out.dpr = win.devicePixelRatio;
	return JSON.stringify(out, null, 1);
})()
