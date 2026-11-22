'use strict';

// No browser or npm dependencies: execute the shipped Output / Debug State splitter script against
// the small DOM surface it uses. Run with: node --test src/test/js/debug-split.test.js
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');
const vm = require('node:vm');

const script = fs.readFileSync(path.resolve(__dirname, '../../main/resources/debug-split.js'), 'utf8');

class Element {
    constructor(id) {
        this.id = id;
        this.attributes = {};
        this.listeners = {};
        this.properties = {};
        this.style = {setProperty: (name, value) => { this.properties[name] = value; }};
    }

    setAttribute(name, value) {
        this.attributes[name] = String(value);
    }

    getAttribute(name) {
        return Object.hasOwn(this.attributes, name) ? this.attributes[name] : null;
    }

    addEventListener(type, listener) {
        (this.listeners[type] = this.listeners[type] || []).push(listener);
    }

    fire(type, fields = {}) {
        const event = Object.assign({prevented: false}, fields);
        event.preventDefault = () => { event.prevented = true; };
        for (const listener of this.listeners[type] || []) listener(event);
        return event;
    }
}

function storage(initial) {
    const values = new Map(initial === undefined ? [] : [['teebox-debug-split', initial]]);
    return {
        values,
        getItem: key => (values.has(key) ? values.get(key) : null),
        setItem: (key, value) => { values.set(key, String(value)); },
        removeItem: key => { values.delete(key); },
    };
}

const blocked = {
    getItem() { throw new Error('SecurityError'); },
    setItem() { throw new Error('SecurityError'); },
    removeItem() { throw new Error('SecurityError'); },
};

// The debug page's workbench: 1px border at x=40, 1006px inside it, a 6px bar — so the two panes
// share exactly 1000px and the pane edge sits at x=41.
function page({stored, localStorage = storage(stored), withWorkbench = true, width = 1006} = {}) {
    const workbench = new Element('dbg-workbench');
    workbench.clientWidth = width;
    workbench.clientLeft = 1;
    workbench.getBoundingClientRect = () => ({left: 40});
    const splitter = new Element('dbg-splitter');
    splitter.offsetWidth = 6;
    splitter.captured = [];
    splitter.setPointerCapture = id => splitter.captured.push(id);
    const classes = new Set();
    const elements = new Map([['dbg-splitter', splitter]]);
    if (withWorkbench) elements.set('dbg-workbench', workbench);
    vm.runInNewContext(script, {
        document: {
            getElementById: id => elements.get(id) || null,
            body: {classList: {add: name => classes.add(name), remove: name => classes.delete(name)}},
        },
        window: {localStorage},
    });
    const share = () => parseFloat(workbench.properties['--dbg-output-share']);
    return {workbench, splitter, classes, localStorage, share};
}

// Where the pointer must be for Output to get `share` percent of the 1000px.
const at = share => 41 + share * 10 + 3;

test('starts at Output 2 : Debug State 1', () => {
    const p = page();
    assert.equal(p.workbench.properties['--dbg-output-share'], 200 / 3 + 'fr');
    assert.equal(p.workbench.properties['--dbg-state-share'], 100 - 200 / 3 + 'fr');
    assert.equal(p.splitter.getAttribute('aria-valuenow'), '67');
});

test('starts at the split this browser remembers', () => {
    const p = page({stored: '41.4'});
    assert.equal(p.workbench.properties['--dbg-output-share'], '41.4fr');
    assert.equal(p.workbench.properties['--dbg-state-share'], 100 - 41.4 + 'fr');
    assert.equal(p.splitter.getAttribute('aria-valuenow'), '41');
    for (const unusable of ['', 'wide', '0', '100', '-5', '150']) {
        assert.equal(page({stored: unusable}).share(), 200 / 3, unusable);
    }
});

test('dragging the bar shares the width and is remembered', () => {
    const p = page();
    const down = p.splitter.fire('pointerdown', {button: 0, pointerId: 7});
    assert.equal(down.prevented, true, 'no text selection starts');
    assert.deepEqual(p.splitter.captured, [7]);
    assert.equal(p.classes.has('dbg-resizing'), true);

    p.splitter.fire('pointermove', {pointerId: 7, clientX: at(50)});
    assert.equal(p.share(), 50);
    assert.equal(p.workbench.properties['--dbg-state-share'], '50fr');
    assert.equal(p.splitter.getAttribute('aria-valuenow'), '50');
    p.splitter.fire('pointermove', {pointerId: 8, clientX: at(30)});
    assert.equal(p.share(), 50, 'another pointer does not move it');
    assert.equal(p.localStorage.values.size, 0, 'remembered only when the drag ends');

    p.splitter.fire('pointerup', {pointerId: 7});
    assert.equal(p.classes.has('dbg-resizing'), false);
    assert.equal(p.localStorage.getItem('teebox-debug-split'), '50');
    p.splitter.fire('pointermove', {pointerId: 7, clientX: at(30)});
    assert.equal(p.share(), 50, 'no drag after the button is released');

    p.splitter.fire('pointerdown', {button: 0, pointerId: 9});
    p.splitter.fire('pointermove', {pointerId: 9, clientX: at(41.37)});
    p.splitter.fire('pointerup', {pointerId: 9});
    assert.equal(p.localStorage.getItem('teebox-debug-split'), '41.4', 'kept to one decimal');
});

test('only a primary-button drag moves it, and a cancelled drag ends', () => {
    const p = page();
    p.splitter.fire('pointerdown', {button: 2, pointerId: 1});
    p.splitter.fire('pointermove', {pointerId: 1, clientX: at(40)});
    assert.equal(p.share(), 200 / 3);
    assert.equal(p.classes.size, 0);

    p.splitter.fire('pointerdown', {button: 0, pointerId: 2});
    p.splitter.fire('pointermove', {pointerId: 2, clientX: at(40)});
    p.splitter.fire('pointercancel', {pointerId: 2});
    assert.equal(p.classes.size, 0);
    assert.equal(p.localStorage.getItem('teebox-debug-split'), '40');
});

test('neither pane gets narrower than its minimum', () => {
    const p = page();
    p.splitter.fire('pointerdown', {button: 0, pointerId: 1});
    p.splitter.fire('pointermove', {pointerId: 1, clientX: 0});
    assert.equal(p.share(), 24, 'Output keeps 240px of 1000px');
    p.splitter.fire('pointermove', {pointerId: 1, clientX: 5000});
    assert.equal(p.share(), 72, 'Debug State keeps 280px of 1000px');
});

test('arrow keys move it 2% at a time', () => {
    const p = page({stored: '50'});
    assert.equal(p.splitter.fire('keydown', {key: 'ArrowRight'}).prevented, true);
    assert.equal(p.share(), 52);
    p.splitter.fire('keydown', {key: 'ArrowLeft'});
    p.splitter.fire('keydown', {key: 'ArrowLeft'});
    assert.equal(p.share(), 48);
    assert.equal(p.localStorage.getItem('teebox-debug-split'), '48');
    assert.equal(p.splitter.fire('keydown', {key: 'Tab'}).prevented, false, 'other keys are left alone');
    assert.equal(p.share(), 48);

    const edge = page({stored: '71'});
    edge.splitter.fire('keydown', {key: 'ArrowRight'});
    assert.equal(edge.share(), 72, 'stops at the minimum');
});

test('a double-click puts back the default and forgets the split', () => {
    const p = page({stored: '30'});
    p.splitter.fire('dblclick');
    assert.equal(p.share(), 200 / 3);
    assert.equal(p.localStorage.getItem('teebox-debug-split'), null);
});

test('without storage the bar still works for this page', () => {
    const p = page({localStorage: blocked});
    assert.equal(p.share(), 200 / 3);
    p.splitter.fire('pointerdown', {button: 0, pointerId: 1});
    p.splitter.fire('pointermove', {pointerId: 1, clientX: at(45)});
    p.splitter.fire('pointerup', {pointerId: 1});
    p.splitter.fire('keydown', {key: 'ArrowRight'});
    p.splitter.fire('dblclick');
    assert.equal(p.share(), 200 / 3);
});

test('a workbench too narrow for both minimums is not clamped', () => {
    // The stacked (narrow-window) layout hides the bar; the CSS minimums decide the widths there.
    const p = page({stored: '50', width: 406});
    p.splitter.fire('keydown', {key: 'ArrowLeft'});
    assert.equal(p.share(), 48);
});

test('a page without the workbench is left alone', () => {
    const p = page({withWorkbench: false});
    assert.deepEqual(p.splitter.listeners, {});
    assert.equal(p.splitter.getAttribute('aria-valuenow'), null);
});
