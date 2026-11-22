'use strict';

// No browser or npm dependencies: execute the shipped in-place save script against the small DOM
// surface it uses. Run with: node --test src/test/js/script-save.test.js
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');
const vm = require('node:vm');

const script = fs.readFileSync(path.resolve(__dirname, '../../main/resources/script-save.js'), 'utf8');

class Element {
    constructor(id, attributes = {}) {
        this.id = id;
        this.attributes = Object.assign({}, attributes);
        this.listeners = {};
        this.style = {};
        this.textContent = '';
        this.className = '';
        this.disabled = false;
        this.parts = {};
        this.events = [];
    }

    getAttribute(name) {
        return Object.hasOwn(this.attributes, name) ? this.attributes[name] : null;
    }

    setAttribute(name, value) {
        this.attributes[name] = String(value);
    }

    hasAttribute(name) {
        return Object.hasOwn(this.attributes, name);
    }

    querySelector(selector) {
        return this.parts[selector] || null;
    }

    addEventListener(type, listener) {
        (this.listeners[type] = this.listeners[type] || []).push(listener);
    }

    dispatchEvent(event) {
        this.events.push(event.type);
    }
}

function button(name, value, attributes) {
    const element = new Element(null, attributes);
    element.name = name;
    element.value = value;
    return element;
}

function versionRow(version, description, sha) {
    const row = new Element(null, {'data-version': version});
    row.parts['.version-description'] = Object.assign(new Element(null), {textContent: description});
    row.parts['.version-sha'] = Object.assign(new Element(null), {textContent: sha});
    return row;
}

function response({status = 200, type = 'application/json; charset=utf-8', body = {}, redirected = false} = {}) {
    return {
        ok: status >= 200 && status < 300,
        status,
        redirected,
        headers: {get: name => (name.toLowerCase() === 'content-type' ? type : null)},
        json: async () => body,
    };
}

const flush = () => new Promise(resolve => setImmediate(resolve));

// The script page as the server renders it for someone who may edit: the version-source form,
// the Versions table, the Updated time and the Run card's version select.
function page({fields = [], withForm = true, withFetch = true, rows = [['2', 'old', 'aaaaaaaaaaaa...'], ['1', 'first', 'bbbbbbbbbbbb...']]} = {}) {
    const elements = new Map();
    const add = element => (elements.set(element.id, element), element);
    const form = withForm ? add(new Element('version-source-form', {action: '/admin/scripts/update-source'})) : null;
    if (form) form.fields = fields;
    const updated = add(Object.assign(new Element('script-updated'), {textContent: '2026-11-20 10:00:00'}));
    const runVersion = add(new Element('run-input-version'));
    const tableRows = rows.map(([version, description, sha]) => versionRow(version, description, sha));
    const body = new Element('body');
    body.appendChild = element => add(element);

    const timers = [];
    const requests = [];
    const answers = [];
    const fetch = (url, options) => {
        requests.push({url, options});
        return new Promise((resolve, reject) => answers.push({resolve, reject}));
    };
    class FormData {
        constructor(target) {
            assert.equal(target, form);
            this.entries = target.fields.slice();
        }

        forEach(callback) {
            for (const [name, value] of this.entries) callback(value, name);
        }
    }
    const context = {
        document: {
            getElementById: id => elements.get(id) || null,
            querySelectorAll: selector => (assert.equal(selector, 'tr[data-version]'), tableRows),
            createElement: () => new Element(null),
            body,
        },
        window: withFetch ? {fetch} : {},
        FormData,
        URLSearchParams,
        Event: class { constructor(type) { this.type = type; } },
        setTimeout(callback, delay) {
            timers.push({callback, delay, cleared: false});
            return timers.length - 1;
        },
        clearTimeout(id) {
            if (timers[id]) timers[id].cleared = true;
        },
    };
    vm.runInNewContext(script, context);

    function submit(submitter, defaultPrevented = false) {
        const event = {submitter, defaultPrevented, prevented: false};
        event.preventDefault = () => { event.prevented = true; };
        for (const listener of form.listeners.submit || []) listener.call(form, event);
        return event;
    }

    return {
        form, updated, runVersion, tableRows, requests, answers, timers, submit,
        toast: () => elements.get('save-toast') || null,
        sent: index => new URLSearchParams(requests[index].options.body),
    };
}

const SOURCE = [['scriptId', 'calc'], ['content', 'a\nb\rc\r\nd'], ['description', 'new one'], ['propsJson', '{}']];
const SAVED = {ok: true, scriptId: 'calc', version: '2', description: 'new one', sha256Short: 'cccccccccccc...', updated: '2026-11-21 14:05:22'};

test('Save posts the form with the pressed button and stays on the page', async () => {
    const p = page({fields: SOURCE});
    const save = button('version', '2', {'data-save-in-place': ''});
    const event = p.submit(save);

    assert.equal(event.prevented, true);
    assert.equal(p.requests.length, 1);
    assert.equal(p.requests[0].url, '/admin/scripts/update-source');
    assert.equal(p.requests[0].options.method, 'POST');
    assert.equal(p.requests[0].options.headers.Accept, 'application/json');
    assert.equal(p.requests[0].options.headers['Content-Type'], 'application/x-www-form-urlencoded;charset=UTF-8');
    const sent = p.sent(0);
    assert.equal(sent.get('scriptId'), 'calc');
    assert.equal(sent.get('content'), 'a\r\nb\r\nc\r\nd', 'line breaks as a form submission sends them');
    assert.equal(sent.get('description'), 'new one');
    assert.equal(sent.get('version'), '2');
    assert.equal(save.disabled, true, 'no second click while saving');

    p.answers[0].resolve(response({body: SAVED}));
    await flush();
    assert.equal(p.tableRows[0].parts['.version-description'].textContent, 'new one');
    assert.equal(p.tableRows[0].parts['.version-sha'].textContent, 'cccccccccccc...');
    assert.equal(p.tableRows[1].parts['.version-description'].textContent, 'first', 'other versions untouched');
    assert.equal(p.updated.textContent, '2026-11-21 14:05:22');
    assert.deepEqual(p.runVersion.events, ['change'], 'the run card reloads its input hint');
    assert.equal(p.toast().textContent, 'Saved version 2.');
    assert.equal(p.toast().className, 'save-toast');
    assert.equal(p.toast().style.display, '');
    assert.equal(save.disabled, false);

    const hide = p.timers.filter(timer => !timer.cleared);
    assert.equal(hide.length, 1);
    assert.equal(hide[0].delay, 4000);
    hide[0].callback();
    assert.equal(p.toast().style.display, 'none');
});

test('Save inputs posts to its own action', async () => {
    const p = page({fields: [['scriptId', 'calc'], ['content', 'x'], ['inputSchemaJson', '{\n}']]});
    const saveInputs = button('version', '2', {
        'data-inputs-save': '', 'data-save-in-place': '', formaction: '/admin/scripts/inputs/calc'});
    p.submit(saveInputs);
    assert.equal(p.requests[0].url, '/admin/scripts/inputs/calc');
    assert.equal(p.sent(0).get('inputSchemaJson'), '{\r\n}');
    assert.equal(p.sent(0).get('version'), '2');
    p.answers[0].resolve(response({body: SAVED}));
    await flush();
    assert.equal(p.toast().textContent, 'Inputs saved to version 2.');
});

test('other submits are left to the browser', () => {
    const p = page({fields: SOURCE});
    const saveAsNew = button('', '', {formaction: '/admin/scripts/register'});
    const debug = button('debugVersion', '2', {formaction: '/admin/scripts/calc/debug'});
    for (const submitter of [saveAsNew, debug]) {
        assert.equal(p.submit(submitter).prevented, false);
    }
    // The syntax pre-check holds the submit (and submits again when it passes); an old browser
    // without event.submitter submits as it always did.
    assert.equal(p.submit(button('version', '2', {'data-save-in-place': ''}), true).prevented, false);
    assert.equal(p.submit(undefined).prevented, false);
    assert.equal(p.requests.length, 0);
});

test('a refused save says why and changes nothing', async () => {
    const p = page({fields: SOURCE});
    const save = button('version', '2', {'data-save-in-place': ''});
    p.submit(save);
    p.answers[0].resolve(response({status: 400, body: {error: 'Line 1:8 - missing expression'}}));
    await flush();
    assert.equal(p.toast().textContent, 'Not saved: Line 1:8 - missing expression');
    assert.equal(p.toast().className, 'save-toast save-toast-err');
    assert.equal(p.toast().getAttribute('aria-live'), 'assertive');
    assert.equal(p.timers.filter(timer => !timer.cleared).length, 0, 'a failure stays');
    assert.equal(p.tableRows[0].parts['.version-description'].textContent, 'old');
    assert.equal(p.updated.textContent, '2026-11-20 10:00:00');
    assert.deepEqual(p.runVersion.events, []);
    assert.equal(save.disabled, false);

    // It goes away when clicked, or when the next save starts.
    for (const listener of p.toast().listeners.click) listener();
    assert.equal(p.toast().style.display, 'none');
    p.submit(save);
    p.answers[1].resolve(response({status: 400, body: {error: 'again'}}));
    await flush();
    assert.equal(p.toast().style.display, '');
    p.submit(save);
    assert.equal(p.toast().style.display, 'none');
});

test('answers that are not a saved result are failures', async () => {
    const cases = [
        [response({type: 'text/html; charset=utf-8', redirected: true}),
            'Not saved: you are signed out. Sign in again in another tab, then save again.'],
        [response({status: 403, type: 'text/html; charset=utf-8'}), 'Not saved: the server answered HTTP 403.'],
        [response({status: 500, body: {}}), 'Not saved: the server answered HTTP 500.'],
        [response({body: {version: '2'}}), 'Not saved: the server answered HTTP 200.'],
    ];
    for (const [answer, message] of cases) {
        const p = page({fields: SOURCE});
        p.submit(button('version', '2', {'data-save-in-place': ''}));
        p.answers[0].resolve(answer);
        await flush();
        assert.equal(p.toast().textContent, message);
        assert.equal(p.tableRows[0].parts['.version-description'].textContent, 'old');
    }
});

test('an unreachable server is a failure', async () => {
    const p = page({fields: SOURCE});
    p.submit(button('version', '2', {'data-save-in-place': ''}));
    p.answers[0].reject(new TypeError('Failed to fetch'));
    await flush();
    assert.equal(p.toast().textContent, 'Not saved: the server could not be reached.');
});

test('one save at a time', async () => {
    const p = page({fields: SOURCE});
    const save = button('version', '2', {'data-save-in-place': ''});
    p.submit(save);
    const again = p.submit(save);
    assert.equal(again.prevented, true, 'the second submit does not leave the page either');
    assert.equal(p.requests.length, 1);
    p.answers[0].resolve(response({body: SAVED}));
    await flush();
    p.submit(save);
    assert.equal(p.requests.length, 2);
});

test('a page without the form, or without fetch, is left alone', () => {
    const withoutForm = page({withForm: false});
    assert.equal(withoutForm.form, null);
    const withoutFetch = page({fields: SOURCE, withFetch: false});
    assert.equal(withoutFetch.form.listeners.submit, undefined);
});
