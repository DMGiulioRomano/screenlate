import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';

const html = readFileSync(new URL('../../main/assets/popup/popup.html', import.meta.url), 'utf8');
const [, policy] = html.match(/http-equiv="Content-Security-Policy" content="([^"]+)"/);
const directives = Object.fromEntries(policy.split(';').map(part => {
    const [name, ...sources] = part.trim().split(/\s+/);
    return [name, sources];
}));

test('the content policy allows only what the app serves', () => {
    const allowed = new Set(["'self'", "'none'", "'unsafe-inline'", 'data:', 'blob:']);
    for (const [name, sources] of Object.entries(directives)) {
        assert.deepEqual(sources.filter(source => !allowed.has(source)), [], name);
    }
    assert.deepEqual(directives['default-src'], ["'self'"]);
    assert.deepEqual(directives['script-src'], ["'self'"]);
});

test('the page itself names no address of the internet', () => {
    assert.doesNotMatch(html, /(?:src|href)\s*=\s*["']?(?:https?:)?\/\//i);
});
