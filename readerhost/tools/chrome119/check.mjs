// Loads the reader assets as the app does (view.html, the MessagePort handshake,
// createView with base64 JSON) in Chrome for Testing 119 = the Galaxy Tab S2's last
// WebView (119.0.6045.193), headless, at the tablet's size. Reports the reader's events
// and page errors, adds one annotation through the bridge, saves a screenshot.
//
// node check.mjs CHROME ASSETS DOC TYPE OUT.png [ANNOTATIONS.json]
// (run.sh sets it all up in a Node container)
import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import puppeteer from 'puppeteer-core';

const [chrome, assets, doc, type, out, annotationsFile] = process.argv.slice(2);
const MIME = { html: 'text/html', js: 'text/javascript', mjs: 'text/javascript', css: 'text/css',
	wasm: 'application/wasm', json: 'application/json', svg: 'image/svg+xml', gif: 'image/gif' };

const server = http.createServer((req, res) => {
	const url = new URL(req.url, 'http://x');
	let file = null;
	if (url.pathname.startsWith('/reader/')) {
		file = path.join(assets, decodeURIComponent(url.pathname.slice('/reader/'.length)));
		if (!file.startsWith(assets)) file = null;
	}
	else if (url.pathname === '/document') file = doc;
	if (!file || !fs.existsSync(file) || fs.statSync(file).isDirectory()) {
		res.writeHead(404); res.end(); return;
	}
	res.writeHead(200, { 'Content-Type': MIME[file.split('.').pop()] || 'application/octet-stream' });
	fs.createReadStream(file).pipe(res);
});
await new Promise(r => server.listen(8123, '127.0.0.1', r));

const browser = await puppeteer.launch({
	executablePath: chrome, headless: 'new',
	args: ['--no-sandbox', '--disable-gpu'],
	defaultViewport: { width: 768, height: 1024, deviceScaleFactor: 2, isMobile: true, hasTouch: true },
});
const page = await browser.newPage();
const errors = [];
const events = [];
page.on('pageerror', e => errors.push('pageerror: ' + e.message));
page.on('console', m => { if (m.type() === 'error') errors.push('console: ' + m.text()); });
await page.exposeFunction('__hostMessage', data => {
	const msg = JSON.parse(data);
	if (msg.handlerName === 'textHandler') events.push(msg.message);
});
await page.goto('http://127.0.0.1:8123/reader/view.html', { waitUntil: 'load' });
await page.evaluate(() => {
	const channel = new MessageChannel();
	channel.port1.onmessage = e => window.__hostMessage(e.data);
	window.postMessage('initPort', '*', [channel.port2]);
});

const waitFor = async (name, ms) => {
	const end = Date.now() + ms;
	while (Date.now() < end) {
		if (events.some(e => e.event === name)) return true;
		await new Promise(r => setTimeout(r, 200));
	}
	return false;
};
const b64 = s => Buffer.from(s).toString('base64');

const report = { type, errors };
report.initialized = await waitFor('onInitialized', 10000);
const annotations = annotationsFile ? JSON.parse(fs.readFileSync(annotationsFile, 'utf8')) : [];
const options = { type, url: 'http://127.0.0.1:8123/document', annotations, colorScheme: 'light', authorName: '' };
await page.evaluate(o => window.createView(o), b64(JSON.stringify(options)));
report.contentInitialized = await waitFor('onViewContentInitialized', 30000);
await new Promise(r => setTimeout(r, 3000));

// One annotation through the bridge, as the selection popup does: copy a given one
if (annotations.length) {
	const a = { ...annotations[0], id: 'HOSTTEST', comment: 'from check.mjs', color: '#5fb236' };
	await page.evaluate(x => window.addAnnotation({ annotation: x }), b64(JSON.stringify(a)));
	await new Promise(r => setTimeout(r, 1500));
	const saved = events.filter(e => e.event === 'onSaveAnnotations').flatMap(e => e.params.annotations);
	report.addedAnnotationSaved = saved.some(x => x.id === 'HOSTTEST');
}
report.events = [...new Set(events.map(e => e.event))];
const outline = events.find(e => e.event === 'onSetOutline');
report.outlineItems = outline ? outline.params.outline.length : 0;
const stats = events.filter(e => e.event === 'onChangeViewStats').pop();
if (stats) report.stats = { pageLabel: stats.params.stats.pageLabel, pagesCount: stats.params.stats.pagesCount };
report.userAgent = await browser.version();

await page.screenshot({ path: out });
console.log(JSON.stringify(report, null, 2));
await browser.close();
server.close();
