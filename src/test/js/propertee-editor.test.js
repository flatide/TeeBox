'use strict';

// No browser or npm dependencies: execute the shipped editor script against a small fake DOM and a
// fake of the browser's editing commands (document.execCommand with its own undo history), then
// press keys in the upgraded textarea. Run with: node --test src/test/js/propertee-editor.test.js
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');
const vm = require('node:vm');

const script = fs.readFileSync(path.resolve(__dirname, '../../main/resources/propertee-editor.js'), 'utf8');

class Node {
    constructor(tag) {
        this.tagName = tag;
        this.className = '';
        this.attributes = {};
        this.listeners = {};
        this.style = {};
        this.children = [];
        this.textContent = '';
        this.innerHTML = '';
        this.scrollTop = 0;
        this.scrollLeft = 0;
        const node = this;
        this.classList = {
            add(name) { if (!node.has(name)) node.className = (node.className + ' ' + name).trim(); },
            remove(name) { node.className = node.className.split(' ').filter(c => c && c !== name).join(' '); },
            toggle(name, on) { (on === undefined ? !node.has(name) : on) ? this.add(name) : this.remove(name); },
            contains: name => node.has(name),
        };
    }

    has(name) {
        return this.className.split(' ').includes(name);
    }

    setAttribute(name, value) { this.attributes[name] = String(value); }
    getAttribute(name) { return Object.hasOwn(this.attributes, name) ? this.attributes[name] : null; }
    hasAttribute(name) { return Object.hasOwn(this.attributes, name); }
    appendChild(child) { this.children.push(child); child.parentNode = this; return child; }
    insertBefore(child) { return this.appendChild(child); }
    querySelector(selector) { return found(selector); }
    querySelectorAll() { return []; }
    addEventListener(type, listener) { (this.listeners[type] = this.listeners[type] || []).push(listener); }
    dispatchEvent(event) { for (const listener of this.listeners[event.type] || []) listener(event); return true; }
}

// The reference panel's Insert button: one node per selector, whichever element renders it.
const queried = new Map();
function found(selector) {
    if (!queried.has(selector)) queried.set(selector, new Node('BUTTON'));
    return queried.get(selector);
}

class TextArea extends Node {
    constructor(doc, value) {
        super('TEXTAREA');
        this.doc = doc;
        this.value = value;
        this.selectionStart = 0;
        this.selectionEnd = 0;
        this.selectionDirection = 'none';
        this.readOnly = false;
        this.clientWidth = 200;
        this.clientHeight = 110;
        this.attributes['data-pt-editor'] = '';
        this.inputs = 0;
        this.addEventListener('input', () => { this.inputs++; });
    }

    setSelectionRange(start, end, direction = 'none') {
        this.selectionEnd = Math.min(end, this.value.length);
        this.selectionStart = Math.min(start, this.selectionEnd);
        this.selectionDirection = direction;
    }

    setRangeText(text, start, end, mode) {
        assert.equal(mode, 'end');
        this.value = this.value.substring(0, start) + text + this.value.substring(end);
        this.setSelectionRange(start + text.length, start + text.length);
    }

    focus() { this.doc.activeElement = this; }
}

// The browser's editing commands on the focused textarea, with one undo history like the browser's.
function editingCommands(doc, supported) {
    const undo = [];
    const redo = [];
    const calls = [];
    const snapshot = ta => ({value: ta.value, start: ta.selectionStart, end: ta.selectionEnd});
    const restore = (ta, state) => {
        ta.value = state.value;
        ta.setSelectionRange(state.start, state.end);
        ta.dispatchEvent({type: 'input'});
    };
    function edit(ta, start, end, text) {
        undo.push(snapshot(ta));
        redo.length = 0;
        ta.value = ta.value.substring(0, start) + text + ta.value.substring(end);
        ta.setSelectionRange(start + text.length, start + text.length);
        ta.dispatchEvent({type: 'input'});
    }
    function execCommand(name, showUi, value) {
        calls.push(value === undefined ? name : name + ':' + value);
        const ta = doc.activeElement;
        if (!supported || !ta || ta.readOnly) return false;
        const start = ta.selectionStart;
        const end = ta.selectionEnd;
        if (name === 'insertText') {
            if (!value) return false;
            edit(ta, start, end, value);
        }
        else if (name === 'delete') {
            if (start !== end) edit(ta, start, end, '');
            else if (start > 0) edit(ta, start - 1, start, '');
        } else if (name === 'forwardDelete') {
            if (start !== end) edit(ta, start, end, '');
            else if (end < ta.value.length) edit(ta, start, start + 1, '');
        } else if (name === 'undo') {
            if (undo.length) { redo.push(snapshot(ta)); restore(ta, undo.pop()); }
        } else if (name === 'redo') {
            if (redo.length) { undo.push(snapshot(ta)); restore(ta, redo.pop()); }
        } else return false;
        return true;
    }
    return {execCommand, calls};
}

function editor(value, {supported = true, panel = false} = {}) {
    const doc = {readyState: 'complete', activeElement: null};
    const ta = new TextArea(doc, value);
    if (panel) ta.setAttribute('data-pt-panel', '');
    new Node('FORM').appendChild(ta);
    const commands = editingCommands(doc, supported);
    Object.assign(doc, {
        querySelectorAll: selector => (assert.equal(selector, 'textarea[data-pt-editor]'), [ta]),
        createElement: tag => {
            const node = new Node(tag.toUpperCase());
            // 8px per character in the editor's font.
            if (tag === 'canvas') node.getContext = () => ({font: '', measureText: text => ({width: text.length * 8})});
            return node;
        },
        createDocumentFragment: () => new Node('#fragment'),
        execCommand: commands.execCommand,
        addEventListener() {},
    });
    const style = {
        lineHeight: '22px', paddingTop: '10px', paddingLeft: '0px', paddingRight: '12px',
        fontStyle: 'normal', fontWeight: '400', fontSize: '13px', fontFamily: 'monospace',
    };
    vm.runInNewContext(script, {
        document: doc,
        window: {getComputedStyle: element => (assert.equal(element, ta), style), localStorage: null},
        Event: class { constructor(type) { this.type = type; } },
        CustomEvent: class { constructor(type, init) { this.type = type; this.detail = init && init.detail; } },
    });
    const box = ta.parentNode.parentNode;   // .pt-editor-body -> .pt-editor
    assert.equal(box.className, 'pt-editor');
    ta.focus();

    function press(key, mods = {}) {
        const code = mods.code || (/^[a-z]$/i.test(key) ? 'Key' + key.toUpperCase() : key);
        const event = Object.assign({key, code, ctrlKey: false, metaKey: false, shiftKey: false, altKey: false,
            isComposing: false, keyCode: 0, defaultPrevented: false}, mods);
        event.preventDefault = () => { event.defaultPrevented = true; };
        for (const listener of ta.listeners.keydown) listener(event);
        return event;
    }
    function caret(start, end = start, direction = 'none') {
        ta.setSelectionRange(start, end, direction);
    }
    const syntax = box.children.find(child => child.className === 'pt-editor-body')
        .children.find(child => child.className === 'pt-editor-syntax');
    return {ta, box, doc, press, caret, calls: commands.calls, syntax};
}

const at = ta => [ta.selectionStart, ta.selectionEnd, ta.selectionDirection];
// Offsets: line 1 is 0-14, line 2 is 16-28 (its text starts at 20), line 3 (empty) is 30, end is 34.
const SOURCE = 'function f() do\n    total = 1\n\nend';

test('Home goes to the first non-blank character, then to the line start; End to the line end', () => {
    const e = editor(SOURCE);
    e.caret(25);
    assert.equal(e.press('Home').defaultPrevented, true);
    assert.deepEqual(at(e.ta), [20, 20, 'none']);
    e.press('Home');
    assert.deepEqual(at(e.ta), [16, 16, 'none']);
    e.press('Home');
    assert.deepEqual(at(e.ta), [20, 20, 'none'], 'and back');
    assert.equal(e.press('End').defaultPrevented, true);
    assert.deepEqual(at(e.ta), [29, 29, 'none']);
    e.caret(30);
    e.press('Home');
    assert.deepEqual(at(e.ta), [30, 30, 'none'], 'an empty line');
    e.caret(0);
    e.press('End');
    assert.deepEqual(at(e.ta), [15, 15, 'none'], 'the first line');
    e.caret(5, 9);
    e.press('Home');
    assert.deepEqual(at(e.ta), [0, 0, 'none'], 'a selection collapses');
    e.caret(32);
    e.press('End');
    assert.deepEqual(at(e.ta), [34, 34, 'none'], 'the last line');

    const blankFirst = editor('\nabc');
    blankFirst.press('Home');
    assert.deepEqual(at(blankFirst.ta), [0, 0, 'none'], 'an empty first line');
});

test('Shift extends the selection from where it started', () => {
    const e = editor(SOURCE);
    e.caret(25);
    e.press('Home', {shiftKey: true});
    assert.deepEqual(at(e.ta), [20, 25, 'backward']);
    e.press('End', {shiftKey: true});
    assert.deepEqual(at(e.ta), [25, 29, 'forward'], 'across the anchor');
    e.caret(22, 25, 'backward');
    e.press('End', {shiftKey: true});
    assert.deepEqual(at(e.ta), [25, 29, 'forward'], 'a backward selection is anchored at its end');
});

test('Ctrl or Cmd with Home / End go to the start / end of the source', () => {
    const e = editor(SOURCE);
    e.caret(25);
    e.press('End', {ctrlKey: true});
    assert.deepEqual(at(e.ta), [34, 34, 'none']);
    e.press('Home', {metaKey: true});
    assert.deepEqual(at(e.ta), [0, 0, 'none']);
    e.caret(25);
    e.press('Home', {ctrlKey: true, shiftKey: true});
    assert.deepEqual(at(e.ta), [0, 25, 'backward']);
});

test('Home and End bring the caret into view', () => {
    const long = '    ' + 'x'.repeat(60);
    const e = editor(long + '\n' + Array.from({length: 19}, (_, i) => 'line ' + i).join('\n'));
    e.caret(10);
    e.press('End');
    assert.equal(e.ta.scrollLeft, 64 * 8 - 200 + 2 * 12);
    assert.equal(e.syntax.scrollLeft, e.ta.scrollLeft, 'the highlighted text follows');
    e.press('Home');
    assert.equal(e.ta.scrollLeft, 4 * 8 - 12, 'the first non-blank character, with a margin');
    e.press('Home');
    assert.equal(e.ta.scrollLeft, 0);
    e.press('End', {ctrlKey: true});
    assert.equal(e.ta.scrollTop, 10 + 19 * 22 + 22 + 10 - 110, 'the last of 20 lines');
    assert.equal(e.syntax.scrollTop, e.ta.scrollTop);
    e.press('Home', {ctrlKey: true});
    assert.equal(e.ta.scrollTop, 0);
    e.caret(74);
    e.ta.scrollTop = 0;
    e.press('End');
    assert.equal(e.ta.scrollTop, 0, 'a line already in view does not scroll');

    // A tab counts to the next multiple of four columns (tab-size:4).
    const tabbed = editor('ab\t' + 'x'.repeat(30));
    tabbed.press('End');
    assert.equal(tabbed.ta.scrollLeft, (4 + 30) * 8 - 200 + 2 * 12);
});

test('Home and End work in a read-only editor too, but not with Alt or while composing', () => {
    const e = editor(SOURCE);
    e.ta.readOnly = true;
    e.caret(25);
    e.press('End');
    assert.deepEqual(at(e.ta), [29, 29, 'none']);
    e.ta.readOnly = false;
    assert.equal(e.press('Home', {altKey: true}).defaultPrevented, false);
    assert.equal(e.press('Home', {isComposing: true}).defaultPrevented, false);
    assert.equal(e.press('End', {keyCode: 229}).defaultPrevented, false);
    assert.deepEqual(at(e.ta), [29, 29, 'none']);
});

test('Delete removes the character after the caret, or the selection', () => {
    const e = editor('abc\ndef');
    e.caret(1);
    assert.equal(e.press('Delete').defaultPrevented, true);
    assert.equal(e.ta.value, 'ac\ndef');
    e.caret(2);
    e.press('Delete');
    assert.equal(e.ta.value, 'acdef', 'a line break too');
    e.caret(1, 3);
    e.press('Delete');
    assert.equal(e.ta.value, 'aef');
    e.caret(3);
    e.press('Delete');
    assert.equal(e.ta.value, 'aef', 'nothing after the end');
    assert.deepEqual(e.calls.filter(call => call === 'forwardDelete').length, 4);
    for (const mods of [{shiftKey: true}, {ctrlKey: true}, {metaKey: true}, {altKey: true}, {isComposing: true}]) {
        assert.equal(e.press('Delete', mods).defaultPrevented, false, JSON.stringify(mods));
    }
    e.ta.readOnly = true;
    e.caret(0);
    assert.equal(e.press('Delete').defaultPrevented, false);
    assert.equal(e.ta.value, 'aef');
});

test('without the browser editing commands, Delete still deletes', () => {
    const e = editor('a\u{1F600}b', {supported: false});
    e.caret(1);
    e.press('Delete');
    assert.equal(e.ta.value, 'ab', 'the whole emoji');
    assert.deepEqual(at(e.ta), [1, 1, 'none']);
    e.caret(0, 1);
    e.press('Delete');
    assert.equal(e.ta.value, 'b');
    e.caret(1);
    const inputs = e.ta.inputs;
    e.press('Delete');
    assert.equal(e.ta.value, 'b');
    assert.equal(e.ta.inputs, inputs, 'nothing to delete at the end');
});

test('Insert switches overwrite mode: a typed character replaces the next one', () => {
    const e = editor('abcd\nef');
    assert.equal(e.press('Insert').defaultPrevented, true);
    assert.equal(e.box.classList.contains('pt-editor-overwrite'), true);
    e.caret(1);
    assert.equal(e.press('X').defaultPrevented, true);
    assert.equal(e.ta.value, 'aXcd\nef');
    assert.deepEqual(at(e.ta), [2, 2, 'none']);
    e.press(' ');
    assert.equal(e.ta.value, 'aX d\nef');
    e.caret(4);
    assert.equal(e.press('Y').defaultPrevented, false, 'at a line end it inserts');
    e.caret(5, 7);
    assert.equal(e.press('Y').defaultPrevented, false, 'over a selection the browser replaces it');
    e.caret(5);
    for (const mods of [{ctrlKey: true}, {metaKey: true}, {altKey: true}, {isComposing: true}, {keyCode: 229}]) {
        assert.equal(e.press('q', mods).defaultPrevented, false, JSON.stringify(mods));
    }
    assert.equal(e.ta.value, 'aX d\nef');

    assert.equal(e.press('Insert', {shiftKey: true}).defaultPrevented, false, 'Shift+Insert is paste');
    assert.equal(e.box.classList.contains('pt-editor-overwrite'), true);
    e.press('Insert');
    assert.equal(e.box.classList.contains('pt-editor-overwrite'), false);
    assert.equal(e.press('Z').defaultPrevented, false, 'back to inserting');

    e.ta.readOnly = true;
    e.press('Insert');
    assert.equal(e.box.classList.contains('pt-editor-overwrite'), false, 'a read-only editor does not switch');
});

test('on macOS a PC keyboard\'s Insert key arrives as Help, and switches overwrite mode too', () => {
    const e = editor('abc');
    assert.equal(e.press('Help', {code: 'Insert'}).defaultPrevented, true, 'Chrome');
    assert.equal(e.box.classList.contains('pt-editor-overwrite'), true);
    e.press('Help', {code: 'Help'});
    assert.equal(e.box.classList.contains('pt-editor-overwrite'), false, 'Safari');
    e.press('Unidentified', {code: 'Insert'});
    assert.equal(e.box.classList.contains('pt-editor-overwrite'), true, 'the physical key decides');
    assert.equal(e.press('Help', {code: 'Insert', shiftKey: true}).defaultPrevented, false);
    assert.equal(e.box.classList.contains('pt-editor-overwrite'), true);
});

test('Ctrl/Cmd+Z undoes; Ctrl+Y, Ctrl+Shift+Z and Cmd+Shift+Z redo', () => {
    const e = editor('ab');
    e.caret(2);
    e.press('Tab');
    e.press('Tab');
    assert.equal(e.ta.value, 'ab        ');
    assert.equal(e.press('z', {ctrlKey: true}).defaultPrevented, true);
    assert.equal(e.ta.value, 'ab    ');
    e.press('z', {metaKey: true});
    assert.equal(e.ta.value, 'ab');
    assert.equal(e.press('Z', {ctrlKey: true, shiftKey: true}).defaultPrevented, true);
    assert.equal(e.ta.value, 'ab    ');
    e.press('y', {ctrlKey: true});
    assert.equal(e.ta.value, 'ab        ');
    e.press('ㅋ', {metaKey: true, code: 'KeyZ'});
    assert.equal(e.ta.value, 'ab    ', 'a Korean layout');
    e.press('Z', {metaKey: true, shiftKey: true});
    assert.equal(e.ta.value, 'ab        ');
    assert.deepEqual(e.calls.filter(call => call === 'undo' || call === 'redo'),
        ['undo', 'undo', 'redo', 'redo', 'undo', 'redo']);

    for (const [key, mods] of [['y', {metaKey: true}], ['z', {ctrlKey: true, altKey: true}],
        ['y', {ctrlKey: true, shiftKey: true}], ['z', {}], [';', {ctrlKey: true, code: 'KeyZ'}]]) {
        assert.equal(e.press(key, mods).defaultPrevented, false, key + JSON.stringify(mods));
    }
    e.ta.readOnly = true;
    assert.equal(e.press('z', {ctrlKey: true}).defaultPrevented, false);
    assert.equal(e.ta.value, 'ab        ');
});

test('undo and redo keys keep their native meaning where the browser cannot run them', () => {
    const e = editor('ab', {supported: false});
    assert.equal(e.press('z', {metaKey: true}).defaultPrevented, false);
    assert.equal(e.press('y', {ctrlKey: true}).defaultPrevented, false);
});

test("the editor's own edits are each one undo step", () => {
    const e = editor('if x then\n    a = 1\n    // b = 2');
    e.caret(9);
    e.press('Enter');
    assert.equal(e.ta.value, 'if x then\n    \n    a = 1\n    // b = 2', 'Enter indents after then');
    assert.deepEqual(at(e.ta), [14, 14, 'none']);
    e.press('Tab');
    assert.equal(e.ta.value, 'if x then\n        \n    a = 1\n    // b = 2');
    e.caret(18);
    e.press('Tab', {shiftKey: true});
    assert.equal(e.ta.value, 'if x then\n    \n    a = 1\n    // b = 2');
    assert.deepEqual(at(e.ta), [14, 14, 'none']);
    e.caret(20, 22);
    e.press('/', {ctrlKey: true});
    assert.equal(e.ta.value, 'if x then\n    \n    // a = 1\n    // b = 2');
    assert.deepEqual(at(e.ta), [23, 25, 'none']);
    e.caret(36);
    e.press('/', {metaKey: true});
    assert.equal(e.ta.value, 'if x then\n    \n    // a = 1\n    b = 2');
    assert.deepEqual(at(e.ta), [33, 33, 'none'], 'the caret stays on its character');

    const steps = [];
    while (e.ta.value !== 'if x then\n    a = 1\n    // b = 2' && steps.length < 10) {
        e.press('z', {ctrlKey: true});
        steps.push(e.ta.value);
    }
    assert.equal(steps.length, 5, 'Enter, Tab, Shift+Tab and two comment toggles');
    e.press('y', {ctrlKey: true});
    assert.equal(e.ta.value, 'if x then\n    \n    a = 1\n    // b = 2');
});

test('Enter replaces a selection, keeping the indent', () => {
    const e = editor('    a = 123');
    e.caret(8, 10);
    e.press('Enter');
    assert.equal(e.ta.value, '    a = \n    3');
    e.press('z', {ctrlKey: true});
    assert.equal(e.ta.value, '    a = 123');
});

test('Insert from the reference panel goes in at the caret as one undo step', () => {
    const e = editor('x = \nend', {panel: true});
    const panel = e.box.parentNode.children.find(child => child.className === 'pt-fn-panel');
    const list = panel.children.find(child => child.className === 'pt-fn-list');
    list.dispatchEvent({type: 'click', target: {closest: () => ({getAttribute: () => 'LEN'})}});
    e.caret(4, 5);
    e.doc.activeElement = null;   // the click moved the focus to the button
    found('.pt-fn-insert').dispatchEvent({type: 'click'});
    assert.equal(e.ta.value, 'x = LEN()end');
    assert.equal(e.doc.activeElement, e.ta, 'back in the editor');
    e.press('z', {ctrlKey: true});
    assert.equal(e.ta.value, 'x = \nend');
});

test('without the browser editing commands the edits still happen', () => {
    const e = editor('do\nx', {supported: false});
    e.caret(2);
    const inputs = e.ta.inputs;
    e.press('Enter');
    assert.equal(e.ta.value, 'do\n    \nx');
    assert.deepEqual(at(e.ta), [7, 7, 'none']);
    assert.equal(e.ta.inputs, inputs + 1, 'the page hears about it');
    assert.match(e.syntax.innerHTML, /do/, 're-highlighted');
    e.press('Tab', {shiftKey: true});
    assert.equal(e.ta.value, 'do\n\nx');
    e.caret(5);
    e.press('/', {ctrlKey: true});
    assert.equal(e.ta.value, 'do\n\n// x');
    e.press('/', {ctrlKey: true});
    assert.equal(e.ta.value, 'do\n\nx');
    e.press('Insert');
    e.caret(4);
    e.press('y');
    assert.equal(e.ta.value, 'do\n\ny');
});

test('an Enter or Tab that adds nothing does not reach the browser history', () => {
    const e = editor('plain');
    e.caret(5);
    assert.equal(e.press('Enter').defaultPrevented, false, 'no indent: the browser inserts the line break');
    e.caret(0);
    e.press('Tab', {shiftKey: true});
    assert.equal(e.ta.value, 'plain', 'nothing to dedent');
    assert.deepEqual(e.calls, []);
});

test('Tab and Shift+Tab over several lines indent and outdent each of them', () => {
    const source = 'a = 1\n\nif x then\n  b = 2\nend';
    const e = editor(source);
    e.caret(2, 19);
    assert.equal(e.press('Tab').defaultPrevented, true);
    assert.equal(e.ta.value, '    a = 1\n\n    if x then\n      b = 2\nend', 'an empty line stays empty');
    assert.deepEqual(at(e.ta), [0, 36, 'none'], 'the lines stay selected');
    e.press('Tab');
    assert.equal(e.ta.value, '        a = 1\n\n        if x then\n          b = 2\nend');
    e.press('Tab', {shiftKey: true});
    e.press('Tab', {shiftKey: true});
    assert.equal(e.ta.value, source);
    assert.deepEqual(at(e.ta), [0, 24, 'none']);
    e.press('Tab', {shiftKey: true});
    assert.equal(e.ta.value, 'a = 1\n\nif x then\nb = 2\nend', 'up to 4 spaces come off');
    e.press('z', {ctrlKey: true});
    assert.equal(e.ta.value, source, 'one undo step each');
    e.press('z', {ctrlKey: true});
    e.press('z', {ctrlKey: true});
    assert.equal(e.ta.value, '        a = 1\n\n        if x then\n          b = 2\nend');

    const line = editor('a = 1\nb = 2');
    line.caret(0, 6);
    line.press('Tab');
    assert.equal(line.ta.value, '    a = 1\nb = 2', 'a selection ending at a line start leaves that line alone');
    assert.deepEqual(at(line.ta), [0, 9, 'none']);
    line.caret(4, 5);
    line.press('Tab');
    assert.equal(line.ta.value, '         = 1\nb = 2', 'within one line Tab still types the indent over the selection');
});

test('Shift+Tab outdents the caret line by up to 4 spaces or one tab, keeping the caret on its character', () => {
    const e = editor('\tx\n  y\n      z');
    e.caret(5);
    e.press('Tab', {shiftKey: true});
    assert.equal(e.ta.value, '\tx\ny\n      z');
    assert.deepEqual(at(e.ta), [3, 3, 'none']);
    e.caret(1);
    e.press('Tab', {shiftKey: true});
    assert.equal(e.ta.value, 'x\ny\n      z');
    assert.deepEqual(at(e.ta), [0, 0, 'none']);
    e.caret(6, 10);
    e.press('Tab', {shiftKey: true});
    assert.equal(e.ta.value, 'x\ny\n  z');
    assert.deepEqual(at(e.ta), [4, 6, 'none']);
});

test('Ctrl/Cmd+/ over several lines comments them all at one column, or uncomments them all', () => {
    const source = 'if a then\n    x = 1\n\n        // y = 2\n    z = 3\nend';
    const e = editor(source);
    e.caret(12, 40);
    assert.equal(e.press('/', {ctrlKey: true}).defaultPrevented, true);
    assert.equal(e.ta.value, 'if a then\n    // x = 1\n\n    //     // y = 2\n    // z = 3\nend',
        'not all comments: each non-blank line gets one, at the shallowest indent');
    assert.deepEqual(at(e.ta), [10, 56, 'none']);
    e.press('/', {metaKey: true});
    assert.equal(e.ta.value, source, 'all comments: each loses one');
    assert.deepEqual(at(e.ta), [10, 47, 'none']);
    e.press('z', {ctrlKey: true});
    assert.equal(e.ta.value, 'if a then\n    // x = 1\n\n    //     // y = 2\n    // z = 3\nend');
    e.press('z', {ctrlKey: true});
    assert.equal(e.ta.value, source, 'one undo step each');

    const blank = editor('a\n\n\nb');
    blank.caret(2, 3);
    blank.press('/', {ctrlKey: true});
    assert.equal(blank.ta.value, 'a\n\n\nb', 'blank lines alone are left alone');
    assert.deepEqual(blank.calls, []);
    blank.caret(2);
    blank.press('/', {ctrlKey: true});
    assert.equal(blank.ta.value, 'a\n// \n\nb', 'the caret\'s own blank line starts a comment');
    assert.deepEqual(at(blank.ta), [5, 5, 'none']);
});

// Every construct that opens or closes a block, brackets over several lines, and the text beautify
// must not touch: a multi-line string, a block comment.
const MESSY = [
    'function total(items) do',
    'sum = 0',
    '      loop item in items do',
    'if item.ok then',
    'sum = sum + item.n   ',
    '  elseif item.skip then',
    'continue',
    'else',
    '    // not counted',
    'PRINT("bad")',
    '        end',
    'end',
    'return sum',
    'end',
    '',
    '   ',
    'multi result do',
    'thread a: total([1, 2])',
    'monitor 100',
    'PRINT(".")',
    'end',
    'config = {',
    '"name": "x",',
    '"list": [',
    '1, 2',
    ']',
    '}',
    'text = "first  ',   // the blanks at the end are in the string
    '   second  ',
    '  third"   ',   // starts inside the string: kept whole
    '/* note',
    '   keep me',
    '*/',
    'value = LOAD() otherwise err do',
    'PRINT(err)',
    'end',
    'onerror e do',
    '\tPRINT("x")',
    '\tend',
    'end',
].join('\n');
const TIDY = [
    'function total(items) do',
    '    sum = 0',
    '    loop item in items do',
    '        if item.ok then',
    '            sum = sum + item.n',
    '        elseif item.skip then',
    '            continue',
    '        else',
    '            // not counted',
    '            PRINT("bad")',
    '        end',
    '    end',
    '    return sum',
    'end',
    '',
    '',
    'multi result do',
    '    thread a: total([1, 2])',
    'monitor 100',
    '    PRINT(".")',
    'end',
    'config = {',
    '    "name": "x",',
    '    "list": [',
    '        1, 2',
    '    ]',
    '}',
    'text = "first  ',
    '   second  ',
    '  third"   ',
    '/* note',
    '   keep me',
    '*/',
    'value = LOAD() otherwise err do',
    '    PRINT(err)',
    'end',
    'onerror e do',
    '    PRINT("x")',
    'end',
    'end',
].join('\n');

test('Shift+Alt+F re-indents the whole source by its blocks, as one undo step', () => {
    const e = editor(MESSY);
    const execCommand = e.doc.execCommand;
    e.doc.execCommand = (...args) => {   // like Chrome: an input event per line, then the view
        const done = execCommand(...args);   // scrolled to the end of what it inserted
        for (let i = 0; i < 3; i++) e.ta.dispatchEvent({type: 'input'});
        e.ta.scrollTop = 999;
        e.ta.scrollLeft = 999;
        return done;
    };
    let highlights = 0;
    let html = '';
    Object.defineProperty(e.syntax, 'innerHTML', {get: () => html, set: value => { highlights++; html = value; }});
    e.ta.scrollTop = 40;
    e.ta.scrollLeft = 8;
    e.caret(MESSY.indexOf('err)'));
    assert.equal(e.press('F', {shiftKey: true, altKey: true}).defaultPrevented, true);
    assert.equal(e.ta.value, TIDY);
    assert.deepEqual(at(e.ta), [TIDY.indexOf('err)'), TIDY.indexOf('err)'), 'none'], 'the caret stays on its character');
    assert.deepEqual([e.ta.scrollTop, e.ta.scrollLeft], [40, 8], 'the view does not jump');
    assert.deepEqual([e.syntax.scrollTop, e.syntax.scrollLeft], [40, 8], 'and the highlighting stays under the text');
    assert.equal(highlights, 1, 'highlighted once, not on every input event');
    assert.match(html, /PRINT/);
    e.ta.value += 'q';   // typing afterwards is highlighted as before
    e.ta.dispatchEvent({type: 'input'});
    assert.equal(highlights, 2);
    e.ta.value = e.ta.value.slice(0, -1);
    const inserted = e.calls.at(-1);
    assert.ok(inserted.startsWith('insertText:    sum = 0\n'), 'from the first changed line ...');
    assert.ok(inserted.endsWith('    PRINT("x")\nend'), '... to the last');

    const calls = e.calls.length;
    e.press('F', {shiftKey: true, altKey: true});
    assert.equal(e.calls.length, calls, 'a tidy source is left alone');
    e.press('z', {ctrlKey: true});
    assert.equal(e.ta.value, MESSY);
});

test('beautify lines up brackets with the line that opened them, and skips strings and comments', () => {
    const e = editor([
        'PRINT(JOIN([',
        '"a",',
        '"b"',
        '], ","))',
        'if CHECK(a,',
        'b) then',
        'x = 1',
        'end',
        'list = [',
        '{',
        '"a": 1',
        '}',
        ']',
        'if a then b = 1 end',
        'loop x in xs do PRINT(x) end',
        'PRINT("then do (") // do [',
        '/* then */ y = 2',
        'end',
        'end',
        '    z = "a \\" do"',
        '    todo = undo + 1',
        '    w = 1',
    ].join('\n'));
    e.press('F', {shiftKey: true, altKey: true});
    assert.equal(e.ta.value, [
        'PRINT(JOIN([',
        '    "a",',
        '    "b"',
        '], ","))',
        'if CHECK(a,',
        '    b) then',
        '    x = 1',
        'end',
        'list = [',
        '    {',
        '        "a": 1',
        '    }',
        ']',
        'if a then b = 1 end',
        'loop x in xs do PRINT(x) end',
        'PRINT("then do (") // do [',
        '/* then */ y = 2',
        'end',
        'end',
        'z = "a \\" do"',
        'todo = undo + 1',
        'w = 1',
    ].join('\n'));
});

test('after beautify a caret in the indent goes to the text, one past the line end to the new end', () => {
    const e = editor('do\n  x\ny   ');
    e.caret(4);
    e.press('F', {shiftKey: true, altKey: true});
    assert.equal(e.ta.value, 'do\n    x\n    y');
    assert.deepEqual(at(e.ta), [7, 7, 'none']);
    const end = editor('do\ny   \nend');
    end.caret(7);
    end.press('F', {shiftKey: true, altKey: true});
    assert.equal(end.ta.value, 'do\n    y\nend');
    assert.deepEqual(at(end.ta), [8, 8, 'none'], 'still on its line');
});

test('beautify with a selection re-indents just those lines, in their place in the source', () => {
    const e = editor('function f() do\nif a then\nx = 1\nend\nend');
    e.caret(27, 28);
    e.press('F', {shiftKey: true, altKey: true});
    assert.equal(e.ta.value, 'function f() do\nif a then\n        x = 1\nend\nend');
    assert.deepEqual(at(e.ta), [26, 39, 'none']);
    e.caret(16, 42);
    e.press('F', {shiftKey: true, altKey: true});
    assert.equal(e.ta.value, 'function f() do\n    if a then\n        x = 1\n    end\nend');
    assert.deepEqual(at(e.ta), [16, 51, 'none']);
});

test('beautify is Shift+Option+F on a Mac too, and only with Shift and Alt alone', () => {
    const e = editor('do\nx');
    assert.equal(e.press('Ï', {shiftKey: true, altKey: true, code: 'KeyF'}).defaultPrevented, true);
    assert.equal(e.ta.value, 'do\n    x');
    for (const mods of [{shiftKey: true}, {altKey: true}, {shiftKey: true, altKey: true, ctrlKey: true},
        {shiftKey: true, altKey: true, metaKey: true}]) {
        assert.equal(e.press('F', mods).defaultPrevented, false, JSON.stringify(mods));
    }
    const locked = editor('do\nx');
    locked.ta.readOnly = true;
    locked.press('F', {shiftKey: true, altKey: true});
    assert.equal(locked.ta.value, 'do\nx', 'a read-only editor is not changed');
});
