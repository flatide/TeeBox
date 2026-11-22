'use strict';

// No browser or npm dependencies: execute the shipped scripts-page search against the small DOM
// surface it uses. Run with: node --test src/test/js/scripts-search.test.js
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');
const vm = require('node:vm');

const script = fs.readFileSync(path.resolve(__dirname, '../../main/resources/scripts-search.js'), 'utf8');

class Element {
    constructor(id) {
        this.id = id;
        this.children = [];
        this.attributes = {};
        this.listeners = {};
        this.style = {};
        this.textContent = '';
        this.value = '';
    }

    getAttribute(name) {
        return Object.hasOwn(this.attributes, name) ? this.attributes[name] : null;
    }

    addEventListener(type, listener) {
        (this.listeners[type] = this.listeners[type] || []).push(listener);
    }

    dispatch(type) {
        for (const listener of this.listeners[type] || []) listener.call(this, {type, target: this});
    }
}

function row(scriptId, alias) {
    const element = new Element(null);
    element.attributes['data-script-id'] = scriptId;
    if (alias !== undefined) element.attributes['data-alias'] = alias;
    return element;
}

// The scripts page as the server renders it: a search box, the Registered table (or none), and
// the Deleted card when there are deleted scripts.
function page({registered = [], deleted = [], query = '', search = ''} = {}) {
    const elements = new Map();
    const add = element => (elements.set(element.id, element), element);
    const input = add(new Element('scripts-search'));
    input.value = query;
    let rows = null;
    if (registered.length) {
        rows = add(new Element('scripts-rows'));
        rows.children = registered.map(([id, alias]) => row(id, alias));
        add(new Element('scripts-count')).textContent = '(' + registered.length + ')';
        add(new Element('scripts-no-match')).style.display = 'none';
    }
    let deletedRows = null;
    if (deleted.length) {
        add(new Element('deleted-scripts-card'));
        deletedRows = add(new Element('deleted-scripts-rows'));
        deletedRows.children = deleted.map(([id, alias]) => row(id, alias));
        add(new Element('deleted-scripts-count')).textContent = '(' + deleted.length + ')';
    }

    const timers = [];
    const replaced = [];
    const location = {pathname: '/admin/scripts', search, hash: ''};
    const history = {
        state: null,
        replaceState(state, title, url) {
            replaced.push(url);
            const parsed = new URL(url, 'http://teebox.test');
            location.search = parsed.search;
            location.hash = parsed.hash;
        },
    };
    const context = {
        document: {getElementById: id => elements.get(id) || null},
        window: {location, history},
        URLSearchParams,
        setTimeout(fn, ms) {
            timers.push({fn, ms});
            return timers.length;
        },
        clearTimeout(id) {
            if (timers[id - 1]) timers[id - 1].fn = null;
        },
    };
    vm.runInNewContext(script, context);

    return {
        elements, input, rows, deletedRows, timers, replaced, location, history,
        type(text) {
            input.value = text;
            input.dispatch('input');
        },
        // Runs the waits still pending, as the browser would once the typing stops.
        settle() {
            for (const timer of timers.splice(0)) if (timer.fn) timer.fn();
        },
        shown(body) {
            return body.children.filter(r => r.style.display !== 'none').map(r => r.getAttribute('data-script-id'));
        },
        text(id) {
            return elements.get(id).textContent;
        },
        visible(id) {
            return elements.get(id).style.display !== 'none';
        },
    };
}

const SCRIPTS = [['calc_sum', 'Calculate sum'], ['Report_Daily', '일일 보고서'], ['ping']];

test('matches the script ID ignoring case and counts what is shown', () => {
    const p = page({registered: SCRIPTS});
    p.type('REPORT');
    p.settle();
    assert.deepEqual(p.shown(p.rows), ['Report_Daily']);
    assert.equal(p.text('scripts-count'), '(1 of 3)');
    assert.equal(p.visible('scripts-no-match'), false);
});

test('matches the alias, Hangul included, and a script without an alias by its ID', () => {
    const p = page({registered: SCRIPTS});
    p.type('sum');
    p.settle();
    assert.deepEqual(p.shown(p.rows), ['calc_sum']);
    p.type('보고');
    p.settle();
    assert.deepEqual(p.shown(p.rows), ['Report_Daily']);
    p.type('in');
    p.settle();
    assert.deepEqual(p.shown(p.rows), ['ping']);
});

test('an empty or blank query shows every row and the plain count', () => {
    const p = page({registered: SCRIPTS});
    p.type('calc');
    p.settle();
    p.type('   ');
    p.settle();
    assert.deepEqual(p.shown(p.rows), ['calc_sum', 'Report_Daily', 'ping']);
    assert.equal(p.text('scripts-count'), '(3)');
    assert.equal(p.visible('scripts-no-match'), false);
});

test('says so when nothing matches', () => {
    const p = page({registered: SCRIPTS});
    p.type('nothing-like-this');
    p.settle();
    assert.deepEqual(p.shown(p.rows), []);
    assert.equal(p.text('scripts-count'), '(0 of 3)');
    assert.equal(p.visible('scripts-no-match'), true);
});

test('filters the deleted scripts too and leaves their card out when none match', () => {
    const p = page({registered: SCRIPTS, deleted: [['old_calc', 'Old calculator'], ['legacy_job']]});
    p.type('calc');
    p.settle();
    assert.deepEqual(p.shown(p.rows), ['calc_sum']);
    assert.deepEqual(p.shown(p.deletedRows), ['old_calc']);
    assert.equal(p.text('deleted-scripts-count'), '(1 of 2)');
    assert.equal(p.visible('deleted-scripts-card'), true);
    p.type('ping');
    p.settle();
    assert.equal(p.visible('deleted-scripts-card'), false);
    p.type('');
    p.settle();
    assert.equal(p.visible('deleted-scripts-card'), true);
    assert.equal(p.text('deleted-scripts-count'), '(2)');
});

test('with only deleted scripts, the search filters them', () => {
    const p = page({deleted: [['old_calc'], ['legacy_job']]});
    p.type('legacy');
    p.settle();
    assert.deepEqual(p.shown(p.deletedRows), ['legacy_job']);
});

test('a query the server put back into the box is applied at once', () => {
    const p = page({registered: SCRIPTS, query: 'ping', search: '?q=ping'});
    assert.equal(p.timers.length, 0);
    assert.deepEqual(p.shown(p.rows), ['ping']);
    assert.equal(p.text('scripts-count'), '(1 of 3)');
});

test('typing waits for the last key and keeps the query in the address', () => {
    const p = page({registered: SCRIPTS});
    p.type('c');
    p.type('ca');
    p.type('calc sum');
    assert.deepEqual(p.shown(p.rows), ['calc_sum', 'Report_Daily', 'ping'], 'nothing filtered before the wait');
    p.settle();
    assert.deepEqual(p.replaced, ['/admin/scripts?q=calc+sum'], 'one filter, for the last key');
    p.type('');
    p.settle();
    assert.equal(p.replaced.at(-1), '/admin/scripts');
});

test('other parameters of the address are kept', () => {
    const p = page({registered: SCRIPTS, search: '?view=compact'});
    p.type('ping');
    p.settle();
    assert.equal(p.replaced.at(-1), '/admin/scripts?view=compact&q=ping');
});

test('a refused address update does not stop the filter', () => {
    const p = page({registered: SCRIPTS});
    p.history.replaceState = () => {
        throw new Error('SecurityError: too many calls');
    };
    p.type('ping');
    assert.doesNotThrow(() => p.settle());
    assert.deepEqual(p.shown(p.rows), ['ping']);
});

test('a page without the search box is left alone', () => {
    const context = {document: {getElementById: () => null}, window: {}, URLSearchParams,
        setTimeout() { throw new Error('no timer expected'); }, clearTimeout() {}};
    assert.doesNotThrow(() => vm.runInNewContext(script, context));
});
