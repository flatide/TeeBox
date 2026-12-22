'use strict';

const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');
const vm = require('node:vm');

const script = fs.readFileSync(path.resolve(__dirname, '../../main/resources/admin-session.js'), 'utf8');

function page() {
    const listeners = {};
    const requests = [];
    let now = 100000;
    const document = {
        hidden: false,
        addEventListener(type, handler) { listeners[type] = handler; }
    };
    vm.runInNewContext(script, {
        document,
        Date: {now: () => now},
        fetch(url, options) {
            requests.push([url, options.method, options.redirect]);
            return Promise.resolve();
        }
    });
    return {
        document, requests,
        advance(ms) { now += ms; },
        emit(type, overrides) {
            listeners[type]({type, isTrusted: true, target: {}, ...overrides});
        }
    };
}

test('continued editing renews a session with at most one request per minute', () => {
    const p = page();
    p.emit('keydown');
    p.emit('input');
    p.advance(59999);
    p.emit('wheel');
    assert.deepEqual(p.requests, [['/admin/session/touch', 'POST', 'manual']]);
    p.advance(1);
    p.emit('input');
    assert.equal(p.requests.length, 2);
    p.advance(60 * 60 * 1000);
    assert.equal(p.requests.length, 2);
    p.emit('pointerdown');
    assert.equal(p.requests.length, 3);
});

test('background activity, synthetic input and logout do not send a touch', () => {
    const p = page();
    p.emit('input', {isTrusted: false});
    p.emit('pointerdown', {target: {closest: selector => selector.includes('/admin/logout')}});
    p.document.hidden = true;
    p.emit('keydown');
    assert.deepEqual(p.requests, []);
    p.document.hidden = false;
    p.emit('wheel');
    assert.equal(p.requests.length, 1);
});

test('scrolling over links counts but navigation already sends its own request', () => {
    const p = page();
    const link = {closest: selector => selector.startsWith('a[')};
    p.emit('pointerdown', {target: link});
    p.emit('keydown', {target: link, key: 'Enter'});
    assert.equal(p.requests.length, 0);
    p.emit('wheel', {target: link});
    p.advance(60000);
    p.emit('keydown', {target: link, key: 'PageDown'});
    assert.equal(p.requests.length, 2);
});
