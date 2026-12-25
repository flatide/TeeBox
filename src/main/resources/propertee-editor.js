/* ProperTee code editor for the TeeBox admin UI.
 *
 * Ported from the ProperTee playground (propertee-js/docs/index.html). The syntax highlighter
 * (highlightSyntax/escapeHtml) and the builtin catalog (RESULT_NOTE/BUILTIN_DOCS) are copied VERBATIM
 * (last synced: spec v0.31.0 — number patterns, TEXT, ALIGN_LEFT/ALIGN_RIGHT/ALIGN_CENTER; v0.30.0 —
 * rounding digits, TRUNC, FORMAT, PRINTF). When the language gains builtins, re-diff against the playground and sync; playground-only
 * annotations ("in-memory FS", mocked SHELL/HTTP notes) are intentionally NOT carried over. Each
 * entry's output is what its sample prints on TeeBox: it differs from the playground's for ENV
 * (mocked there) and FAIL (a JS runtime message), and outputNote marks one that varies or depends on
 * the server.
 * TeeBox-only host builtins (SHELL_HOST/STREAM_FILE/THUMBNAIL) are kept on separate, clearly-marked
 * lines/categories so the verbatim parts stay diffable.
 * Only the wiring is new: it progressively upgrades any <textarea data-pt-editor> into a highlighted
 * editor (transparent textarea over a <pre> syntax overlay + line gutter), works for multiple editors
 * on a page, and optionally attaches a builtin-function reference panel (data-pt-panel). A textarea
 * with data-pt-breakpoints gets the playground's clickable breakpoint gutter plus separate current
 * debug-line (yellow) and positioned-error (red) highlights. No external dependency.
 */
(function () {
    'use strict';

    // ---- verbatim from the playground ----
    function escapeHtml(str) {
        return String(str).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
    }

    function highlightSyntax(code) {
        var builtins = 'PRINT|PRINTF|FORMAT|TEXT|ALIGN_LEFT|ALIGN_RIGHT|ALIGN_CENTER|SUM|MAX|MIN|ABS|FLOOR|CEIL|ROUND|TRUNC|LEN|TO_NUMBER|TO_STRING|TYPE_OF|SLEEP|PUSH|POP|CONCAT|SLICE|CHARS|SPLIT|WORDS|JOIN|SUBSTRING|UPPERCASE|LOWERCASE|TRIM|CONTAINS|STARTS_WITH|ENDS_WITH|FIND|FIND_FIRST|FIND_LAST|MATCHES|REGEX_FIND|REGEX_FIND_ALL|REPLACE|HAS_KEY|GET|KEYS|VALUES|ENTRIES|MERGE|REMOVE_KEY|SORT|SORT_DESC|SORT_BY|SORT_BY_DESC|REVERSE|RANDOM|MILTIME|DATE|TIME|STOP_THREAD|KILL_THREAD|PROGRESS|JSON_PARSE|JSON_FORMAT|ENV|FILE_EXISTS|FILE_INFO|READ_FILE|READ_LINES|FILE_LINES|READ_JSON_FILE|WRITE_JSON_FILE|WRITE_FILE|WRITE_LINES|APPEND_FILE|MKDIR|LIST_DIR|LIST_DIR_NAMES|DELETE_FILE|HTTP_GET|HTTP_POST|HTTP|SHELL|SHELL_CTX|FAIL|UNWRAP|OK|ERR|IS_RESULT';
        // TeeBox host builtins (registered by ScriptExecutor) — NOT part of the playground list above;
        // keep them on this separate line so the verbatim line stays diffable against the playground.
        builtins += '|SHELL_HOST|STREAM_FILE|THUMBNAIL';
        var keywords = 'if|then|elseif|else|end|loop|in|do|infinite|limit|break|continue|return|debug|function|thread|multi|monitor|onerror|onstop|otherwise|and|or|not';
        var pattern = new RegExp(
            '(\\/\\*[\\s\\S]*?\\*\\/)'                         // block comments
            + '|(\\/\\/[^\\n]*)'                               // line comments
            + '|("(?:[^"\\\\]|\\\\.)*")'                       // strings
            + '|(\\b(?:' + builtins + ')\\b(?=\\s*\\())'       // built-in functions
            + '|(\\b(?:' + keywords + ')\\b)'                  // keywords
            + '|(\\b(?:true|false|null)\\b)'                   // booleans / null
            + '|(\\b\\d+\\.\\d+\\b|\\b\\d+\\b)'               // numbers
            + '|(::)'                                          // global prefix
            + '|(==|!=|>=|<=|\\.\\.|>|<|[+\\-*\\/%=])'         // operators
            , 'g'
        );
        var result = '';
        var lastIndex = 0;
        var match;
        while ((match = pattern.exec(code)) !== null) {
            if (match.index > lastIndex) {
                result += escapeHtml(code.substring(lastIndex, match.index));
            }
            var text = escapeHtml(match[0]);
            if (match[1]) result += '<span class="syn-cmt">' + text + '</span>';
            else if (match[2]) result += '<span class="syn-cmt">' + text + '</span>';
            else if (match[3]) result += '<span class="syn-str">' + text + '</span>';
            else if (match[4]) result += '<span class="syn-fn">' + text + '</span>';
            else if (match[5]) result += '<span class="syn-kw">' + text + '</span>';
            else if (match[6]) result += '<span class="syn-bool">' + text + '</span>';
            else if (match[7]) result += '<span class="syn-num">' + text + '</span>';
            else if (match[8]) result += '<span class="syn-gl">' + text + '</span>';
            else if (match[9]) result += '<span class="syn-op">' + text + '</span>';
            else result += text;
            lastIndex = pattern.lastIndex;
        }
        if (lastIndex < code.length) {
            result += escapeHtml(code.substring(lastIndex));
        }
        return result + '\n';
    }

    var RESULT_NOTE = 'A Result object: .ok=true with .value as below. On failure .ok=false and .value is an error message (the script keeps running — check res.ok).';
    var BUILTIN_DOCS = [
        { cat: 'I/O', fns: [
            { name: 'PRINT', sig: 'PRINT(args...)', desc: 'Print values separated by spaces.', returns: 'The empty object {} (PRINT is used for its side effect).', fails: 'Does not fail.', sample: 'PRINT("x =", 1 + 2)', output: 'x = 3' },
            { name: 'PRINTF', sig: 'PRINTF(format, values...)', desc: 'Print one line made from format, each {} or {pattern} placeholder replaced by the next value: PRINT(FORMAT(format, values...)) (spec v0.30.0). A pattern draws the number as a spreadsheet does — see TEXT (spec v0.31.0).', returns: 'The empty object {} (PRINTF is used for its side effect).', fails: 'Runtime error if the format is not valid, the values and placeholders differ in number, or a pattern gets a value that is not a number.', sample: 'PRINTF("Total: {#,##0.00} won ({0.0%})", 1234.5, 0.456)', output: 'Total: 1,234.50 won (45.6%)' },
        ]},
        { cat: 'Math', fns: [
            { name: 'SUM', sig: 'SUM(args...)', desc: 'Sum of the numbers given. Each argument is a number or an array of numbers, as a spreadsheet SUM(A1:A10) takes a range (spec v0.36.0).', returns: 'A number (0 with no numbers).', fails: 'Runtime error (stops the script) if an argument is neither a number nor an array of numbers, or the total is too large to represent.', sample: 'PRINT(SUM(1, 2, 3), SUM([1, 2, 3]))', output: '6 6' },
            { name: 'MAX', sig: 'MAX(args...)', desc: 'The largest of the numbers given. Each argument is a number or an array of numbers (spec v0.36.0).', returns: 'A number.', fails: 'Runtime error if there is no number at all, as in MAX() or MAX([]), or an argument is neither a number nor an array of numbers.', sample: 'PRINT(MAX(4, 9, 2), MAX([4, 9], 12))', output: '9 12' },
            { name: 'MIN', sig: 'MIN(args...)', desc: 'The least of the numbers given. Each argument is a number or an array of numbers, so MIN(prices) is the lowest price (spec v0.36.0).', returns: 'A number.', fails: 'Runtime error if there is no number at all, as in MIN() or MIN([]), or an argument is neither a number nor an array of numbers.', sample: 'PRINT(MIN(4, 9, 2), MIN([4, 9]))', output: '2 4' },
            { name: 'ABS', sig: 'ABS(n)', desc: 'Absolute value.', returns: 'A number.', fails: 'Runtime error if n is not a number.', sample: 'PRINT(ABS(-7))', output: '7' },
            { name: 'FLOOR', sig: 'FLOOR(n, [digits])', desc: 'Round down, toward -infinity. With digits, keep that many decimal places; a negative digits rounds to tens, hundreds, ... (spec v0.30.0). The digits PRINT shows are rounded, so FLOOR(0.29, 2) is 0.29.', returns: 'An integer without digits; a decimal with digits.', fails: 'Runtime error if n is not a number, digits is not an integer, or there is a third argument.', sample: 'PRINT(FLOOR(3.8), FLOOR(3.48, 1), FLOOR(-3.48, 1))', output: '3 3.4 -3.5' },
            { name: 'CEIL', sig: 'CEIL(n, [digits])', desc: 'Round up, toward +infinity. With digits, keep that many decimal places; a negative digits rounds to tens, hundreds, ... (spec v0.30.0).', returns: 'An integer without digits; a decimal with digits.', fails: 'Runtime error if n is not a number, digits is not an integer, or there is a third argument.', sample: 'PRINT(CEIL(3.2), CEIL(3.41, 1), CEIL(1201, -2))', output: '4 3.5 1300' },
            { name: 'ROUND', sig: 'ROUND(n, [digits])', desc: 'Round to the nearest; a tie goes away from zero, so ROUND(-2.5) is -3. With digits, keep that many decimal places (spec v0.30.0); the digits PRINT shows are rounded, so ROUND(2.675, 2) is 2.68.', returns: 'An integer without digits; a decimal with digits.', fails: 'Runtime error if n is not a number, digits is not an integer, or there is a third argument.', sample: 'PRINT(ROUND(3.5), ROUND(-2.5), ROUND(2.675, 2))', output: '4 -3 2.68' },
            { name: 'TRUNC', sig: 'TRUNC(n, [digits])', desc: 'Round toward zero, cutting the digits off. With digits, keep that many decimal places (spec v0.30.0).', returns: 'An integer without digits; a decimal with digits.', fails: 'Runtime error if n is not a number, digits is not an integer, or there is a third argument.', sample: 'PRINT(TRUNC(3.48, 1), TRUNC(-3.48, 1), TRUNC(-3.9))', output: '3.4 -3.4 -3' },
            { name: 'RANDOM', sig: 'RANDOM() | RANDOM(min, max)', desc: 'Random decimal [0,1), or random integer in an inclusive range. The single-argument form was removed in spec v0.7.0.', returns: 'A number: decimal in [0,1) with no args, else an integer.', fails: 'Runtime error if called with one argument, arguments are not numbers, a bound is not an integer within ±9,007,199,254,740,991, or min > max.', sample: 'PRINT(RANDOM(1, 6))', output: '4', outputNote: 'varies' },
        ]},
        { cat: 'Conversion', fns: [
            { name: 'TO_NUMBER', sig: 'TO_NUMBER(s)', desc: 'Convert a decimal numeral to a number (spec v0.25.0): an optional sign, digits with an optional fraction (.5 and 5. included), and an optional exponent (1e3, 2.5E-4). Surrounding whitespace — the six TRIM characters — is ignored. Hexadecimal, octal and binary, type suffixes, Infinity and NaN do not convert.', returns: 'A number — an integer for digits-only text within ±9,007,199,254,740,991, otherwise a decimal.', fails: 'Runtime error if s is not a string, is not a decimal numeral (empty text included), or is too large to represent (1e999).', sample: 'PRINT(TO_NUMBER(" 42\\n") + 1, TO_NUMBER("2.5e3"))', output: '43 2500' },
            { name: 'TO_STRING', sig: 'TO_STRING(v)', desc: 'Convert any value to its string form.', returns: 'A string.', fails: 'Does not fail (accepts any value).', sample: 'PRINT(TO_STRING(true))', output: 'true' },
            { name: 'TYPE_OF', sig: 'TYPE_OF(v)', desc: 'Type name of a value.', returns: 'A string: "number", "string", "boolean", "array" or "object". null is the empty object written another way, so it is "object" (spec v0.41.0).', fails: 'Does not fail (accepts any value).', sample: 'PRINT(TYPE_OF([1, 2]))', output: 'array' },
        ]},
        { cat: 'String', fns: [
            { name: 'LEN', sig: 'LEN(s)', desc: 'Length of a string, array, or object.', returns: 'A number.', fails: 'Runtime error for other types (spec v0.7.0).', sample: 'PRINT(LEN("hello"))', output: '5' },
            { name: 'UPPERCASE', sig: 'UPPERCASE(s)', desc: 'Convert to uppercase.', returns: 'A string.', fails: 'Runtime error if s is not a string.', sample: 'PRINT(UPPERCASE("hi"))', output: 'HI' },
            { name: 'LOWERCASE', sig: 'LOWERCASE(s)', desc: 'Convert to lowercase.', returns: 'A string.', fails: 'Runtime error if s is not a string.', sample: 'PRINT(LOWERCASE("HI"))', output: 'hi' },
            { name: 'TRIM', sig: 'TRIM(s)', desc: 'Remove leading/trailing whitespace — exactly the six ASCII characters space, \\t, \\n, \\r, vertical tab and form feed (spec v0.24.0).', returns: 'A string.', fails: 'Runtime error if s is not a string.', sample: 'PRINT("[" + TRIM(" \\t hi \\n") + "]")', output: '[hi]' },
            { name: 'SUBSTRING', sig: 'SUBSTRING(s, start, [length])', desc: 'Up to length characters from position start (1-based); length omitted = the rest of s.', returns: 'A string; past the end there is just less (SUBSTRING("abc", 3, 5) is "c").', fails: 'Runtime error if s is not a string, start is not an integer of 1 or more, or length is not an integer of 0 or more (spec v0.34.0).', sample: 'PRINT(SUBSTRING("ProperTee", 1, 6))', output: 'Proper' },
            { name: 'SPLIT', sig: 'SPLIT(s, delimiter)', desc: 'Split s at every occurrence of the literal delimiter (not regex). Every field is kept — leading, interior and trailing empty strings — so JOIN(SPLIT(s, d), d) == s. For words, use WORDS.', returns: 'An array of strings.', fails: 'Runtime error if either argument is not a string, or the delimiter is empty (spec v0.24.0 — use CHARS for characters).', sample: 'PRINT(SPLIT("a,b,c", ","))\nPRINT(SPLIT(",a,,b,", ","))', output: '[ \'a\', \'b\', \'c\' ]\n[ \'\', \'a\', \'\', \'b\', \'\' ]' },
            { name: 'WORDS', sig: 'WORDS(s)', desc: 'Split s into its whitespace-separated words (spec v0.24.0): runs of whitespace separate words and leading/trailing whitespace is ignored. Whitespace is the same six characters as TRIM.', returns: 'An array of non-empty strings ([] for an empty or all-whitespace string).', fails: 'Runtime error if s is not a string.', sample: 'PRINT(WORDS("    test 1  2"))', output: '[ \'test\', \'1\', \'2\' ]' },
            { name: 'JOIN', sig: 'JOIN(arr, [separator])', desc: 'Join array elements into a string.', returns: 'A string (default separator is "").', fails: 'Runtime error if arr is not an array or separator is not a string.', sample: 'PRINT(JOIN(["a", "b"], "-"))', output: 'a-b' },
            { name: 'CHARS', sig: 'CHARS(s)', desc: 'Split a string into characters.', returns: 'An array of single-character strings.', fails: 'Runtime error if s is not a string.', sample: 'PRINT(CHARS("hi"))', output: '[ \'h\', \'i\' ]' },
            { name: 'CONTAINS', sig: 'CONTAINS(s, sub) / CONTAINS(arr, item)', desc: 'Substring test on a string, or array membership test (spec v0.15.0) — elements compared with == (by value, deep for objects/arrays, strict across types).', returns: 'A boolean.', fails: 'Runtime error if the first argument is not a string or array, or if it is a string and sub is not a string.', sample: 'PRINT(CONTAINS("hello", "ell"))\nPRINT(CONTAINS([1, 2, 3], 2))', output: 'true\ntrue' },
            { name: 'STARTS_WITH', sig: 'STARTS_WITH(s, prefix)', desc: 'Prefix test.', returns: 'A boolean.', fails: 'Runtime error if either argument is not a string.', sample: 'PRINT(STARTS_WITH("hello", "he"))', output: 'true' },
            { name: 'ENDS_WITH', sig: 'ENDS_WITH(s, suffix)', desc: 'Suffix test.', returns: 'A boolean.', fails: 'Runtime error if either argument is not a string.', sample: 'PRINT(ENDS_WITH("hello", "lo"))', output: 'true' },
            { name: 'FIND', sig: 'FIND(s, sub)', desc: 'All 1-based positions where sub occurs in s (spec v0.17.0). Literal match, not regex; ascending, overlapping occurrences included.', returns: 'An array of positions ([] if there is no occurrence).', fails: 'Runtime error if either argument is not a string, or sub is empty.', sample: 'PRINT(FIND("banana", "an"))\nPRINT(FIND("aaa", "aa"))', output: '[ 2, 4 ]\n[ 1, 2 ]' },
            { name: 'FIND_FIRST', sig: 'FIND_FIRST(s, sub)', desc: 'Position of the first occurrence of sub in s (spec v0.17.0). Literal match, not regex.', returns: 'A 1-based position, or 0 if absent — so "if FIND_FIRST(s, sub) > 0" tests presence.', fails: 'Runtime error if either argument is not a string, or sub is empty.', sample: 'PRINT(FIND_FIRST("abcd", "c"))', output: '3' },
            { name: 'FIND_LAST', sig: 'FIND_LAST(s, sub)', desc: 'Position of the last occurrence of sub in s (spec v0.17.0). Literal match, not regex.', returns: 'A 1-based position, or 0 if absent.', fails: 'Runtime error if either argument is not a string, or sub is empty.', sample: 'PRINT(FIND_LAST("banana", "an"))', output: '4' },
            { name: 'MATCHES', sig: 'MATCHES(s, pattern)', desc: 'Regex match test.', returns: 'A boolean (true if pattern matches anywhere in s).', fails: 'Runtime error if arguments are not strings or pattern is an invalid regex.', sample: 'PRINT(MATCHES("abc123", "[0-9]+"))', output: 'true' },
            { name: 'REGEX_FIND', sig: 'REGEX_FIND(s, pattern)', desc: 'Find the first regex match (spec v0.29.0).', returns: 'A match object {match, position, groups, named}: the whole match, its 1-based position, the groups in order (groups.N is group N) and the named groups by name; a group that took no part is {}. {} if there is no match.', fails: 'Runtime error if arguments are not strings or pattern is an invalid regex. NOTE: "no match" is not a failure — it returns {}.', sample: 'm = REGEX_FIND("id=42", "id=(?<n>[0-9]+)")\nPRINT(m.match, m.position, m.groups.1, m.named.n)', output: 'id=42 1 42 42' },
            { name: 'REGEX_FIND_ALL', sig: 'REGEX_FIND_ALL(s, pattern)', desc: 'Find every regex match, left to right and without overlap (spec v0.29.0).', returns: 'An array of match objects like REGEX_FIND\'s ([] if there is no match).', fails: 'Runtime error if arguments are not strings or pattern is an invalid regex.', sample: 'loop m in REGEX_FIND_ALL("id=42, id=7", "id=([0-9]+)") do\n    PRINT(m.position, m.groups.1)\nend', output: '1 42\n8 7' },
            { name: 'REPLACE', sig: 'REPLACE(s, target, replacement)', desc: 'Replace all literal occurrences of target.', returns: 'A string (literal match, not regex).', fails: 'Runtime error if any argument is not a string.', sample: 'PRINT(REPLACE("a.b.c", ".", "-"))', output: 'a-b-c' },
            { name: 'FORMAT', sig: 'FORMAT(format, values...)', desc: 'Build a string (spec v0.30.0): each {} takes the next value as PRINT shows it, and {pattern} writes a number as the pattern draws it (spec v0.31.0) — 0 is a digit always written, # a digit written only when there is one, . the decimal point, a comma groups the integer digits by three, a final % writes the number times 100. {{ and }} are literal braces.', returns: 'A string.', fails: 'Runtime error if the format is not valid, the values and placeholders differ in number, or a pattern gets a value that is not a number.', sample: 'PRINT(FORMAT("{} items, {#,##0} won, order {00000}", 3, 1234567, 42))', output: '3 items, 1,234,567 won, order 00042' },
            { name: 'TEXT', sig: 'TEXT(n, pattern)', desc: 'Write a number as a pattern draws it, as a spreadsheet\'s TEXT does (spec v0.31.0): 0 is a digit always written, # a digit written only when there is one, . the decimal point, a comma in the integer part groups the digits by three, a final % writes the number times 100. Rounding is ROUND\'s, so 2.675 with "0.00" is 2.68.', returns: 'A string.', fails: 'Runtime error if pattern is not a string or not a number pattern, n is not a number, or there is a third argument.', sample: 'PRINT(TEXT(1234567.891, "#,##0.00"), TEXT(7, "000"), TEXT(0.4567, "0.0%"), TEXT(3.5, "0.##"))', output: '1,234,567.89 007 45.7% 3.5' },
            { name: 'ALIGN_LEFT', sig: 'ALIGN_LEFT(value, width)', desc: 'Write the value as PRINT shows it and pad it with spaces on the right to width columns (spec v0.31.0). The width counts screen columns: a Hangul syllable, a Chinese character or most emoji take two. Longer text is not cut.', returns: 'A string.', fails: 'Runtime error if width is not an integer from 0 to 999, or there is a third argument.', sample: 'PRINT("[" + ALIGN_LEFT("ab", 5) + "]", "[" + ALIGN_LEFT("사과", 6) + "]")', output: '[ab   ] [사과  ]' },
            { name: 'ALIGN_RIGHT', sig: 'ALIGN_RIGHT(value, width)', desc: 'Like ALIGN_LEFT, padded on the left (spec v0.31.0), so the numbers of a column line up on the right.', returns: 'A string.', fails: 'Runtime error if width is not an integer from 0 to 999, or there is a third argument.', sample: 'loop row in [["apple", 1500], ["pear", 25000]] do\n    PRINT(ALIGN_LEFT(row.1, 6), ALIGN_RIGHT(TEXT(row.2, "#,##0"), 8))\nend', output: 'apple     1,500\npear     25,000' },
            { name: 'ALIGN_CENTER', sig: 'ALIGN_CENTER(value, width)', desc: 'Like ALIGN_LEFT, padded on both sides; an odd space goes on the right (spec v0.31.0).', returns: 'A string.', fails: 'Runtime error if width is not an integer from 0 to 999, or there is a third argument.', sample: 'PRINT("[" + ALIGN_CENTER("ab", 7) + "]")', output: '[  ab   ]' },
        ]},
        { cat: 'Array', fns: [
            { name: 'PUSH', sig: 'PUSH(arr, values...)', desc: 'Append values (original unchanged).', returns: 'A new array.', fails: 'Runtime error if the first argument is not an array.', sample: 'PRINT(PUSH([1, 2], 3))', output: '[ 1, 2, 3 ]' },
            { name: 'POP', sig: 'POP(arr)', desc: 'Remove the last element (original unchanged).', returns: 'A new array (empty stays empty).', fails: 'Runtime error if the argument is not an array.', sample: 'PRINT(POP([1, 2, 3]))', output: '[ 1, 2 ]' },
            { name: 'CONCAT', sig: 'CONCAT(arrs...)', desc: 'Concatenate arrays.', returns: 'A new array.', fails: 'Runtime error if any argument is not an array.', sample: 'PRINT(CONCAT([1], [2, 3]))', output: '[ 1, 2, 3 ]' },
            { name: 'SLICE', sig: 'SLICE(arr, start, [count])', desc: 'Sub-array of up to count elements from start (1-based); count omitted = rest of the array. Same start+count convention as SUBSTRING (spec v0.7.0).', returns: 'A new array; past the end there are just fewer elements.', fails: 'Runtime error if arr is not an array, start is not an integer of 1 or more, or count is not an integer of 0 or more (spec v0.34.0).', sample: 'PRINT(SLICE([1, 2, 3, 4], 2, 2))', output: '[ 2, 3 ]' },
            { name: 'SORT', sig: 'SORT(arr)', desc: 'Sort ascending.', returns: 'A new array.', fails: 'Runtime error if arr is not an array, or elements are mixed types (must be all numbers or all strings).', sample: 'PRINT(SORT([3, 1, 2]))', output: '[ 1, 2, 3 ]' },
            { name: 'SORT_DESC', sig: 'SORT_DESC(arr)', desc: 'Sort descending.', returns: 'A new array.', fails: 'Runtime error if arr is not an array, or elements are mixed types.', sample: 'PRINT(SORT_DESC([3, 1, 2]))', output: '[ 3, 2, 1 ]' },
            { name: 'SORT_BY', sig: 'SORT_BY(arr, key)', desc: 'Sort objects ascending by a key.', returns: 'A new array of objects.', fails: 'Runtime error if arr is not an array of objects, or the key values are not comparable.', sample: 'PRINT(SORT_BY([{"n": 2}, {"n": 1}], "n"))', output: '[ { "n": 1 }, { "n": 2 } ]' },
            { name: 'SORT_BY_DESC', sig: 'SORT_BY_DESC(arr, key)', desc: 'Sort objects descending by a key.', returns: 'A new array of objects.', fails: 'Runtime error if arr is not an array of objects, or the key values are not comparable.', sample: 'PRINT(SORT_BY_DESC([{"n": 1}, {"n": 2}], "n"))', output: '[ { "n": 2 }, { "n": 1 } ]' },
            { name: 'REVERSE', sig: 'REVERSE(arr)', desc: 'Reverse element order.', returns: 'A new array (any element types).', fails: 'Runtime error if the argument is not an array.', sample: 'PRINT(REVERSE([1, 2, 3]))', output: '[ 3, 2, 1 ]' },
        ]},
        { cat: 'Object', fns: [
            { name: 'HAS_KEY', sig: 'HAS_KEY(obj, key, ...)', desc: 'Key-presence test. With more keys it follows them into nested data, one after another — a string key names a member of an object, an integer key a position in an array (spec v0.38.0).', returns: 'A boolean: true only when every key is there. A step into a number, a string, a boolean or null gives false, not an error.', fails: 'Runtime error if obj is not an object or an array, or a key is not a string or an integer.', sample: 'a = {"b": {"c": 1}}\nPRINT(HAS_KEY(a, "b", "c"), HAS_KEY(a, "b", "c", "d"))', output: 'true false' },
            { name: 'GET', sig: 'GET(obj, key, ...)', desc: 'Read what may not be there (spec v0.38.0). Follows the keys as HAS_KEY does; with otherwise it reads with a fallback: x = GET(a, "b", "c") otherwise 0.', returns: RESULT_NOTE + ' .value = what is there — a number, a string, an object, an array, any value.', fails: 'Returns a Result with .ok=false and a message naming the first step that is not there (GET() b.c.d does not exist). Runtime error if obj is not an object or an array, or a key is not a string or an integer.', sample: 'a = {"b": {"c": 1}}\nd = GET(a, "b", "c", "d") otherwise 0\nPRINT(d, GET(a, "b").value)', output: '0 { "c": 1 }' },
            { name: 'KEYS', sig: 'KEYS(obj)', desc: 'Keys in insertion order.', returns: 'An array of strings.', fails: 'Runtime error if obj is not an object.', sample: 'PRINT(KEYS({"a": 1, "b": 2}))', output: '[ \'a\', \'b\' ]' },
            { name: 'VALUES', sig: 'VALUES(obj)', desc: 'Values in insertion order.', returns: 'An array.', fails: 'Runtime error if obj is not an object.', sample: 'PRINT(VALUES({"a": 1, "b": 2}))', output: '[ 1, 2 ]' },
            { name: 'ENTRIES', sig: 'ENTRIES(obj)', desc: 'Key/value pairs in insertion order.', returns: 'An array of {"key": k, "value": v} objects.', fails: 'Runtime error if obj is not an object.', sample: 'PRINT(ENTRIES({"a": 1}))', output: '[ { "key": \'a\', "value": 1 } ]' },
            { name: 'MERGE', sig: 'MERGE(obj1, obj2)', desc: 'Combine two objects.', returns: 'A new object (obj2 wins on key conflicts).', fails: 'Runtime error if either argument is not an object.', sample: 'PRINT(MERGE({"a": 1}, {"b": 2}))', output: '{ "a": 1, "b": 2 }' },
            { name: 'REMOVE_KEY', sig: 'REMOVE_KEY(obj, key)', desc: 'Drop a key.', returns: 'A new object (no error if the key is absent).', fails: 'Runtime error if obj is not an object or key is not a string.', sample: 'PRINT(REMOVE_KEY({"a": 1, "b": 2}, "a"))', output: '{ "b": 2 }' },
        ]},
        { cat: 'JSON', fns: [
            { name: 'JSON_PARSE', sig: 'JSON_PARSE(s)', desc: 'Parse a JSON string.', returns: RESULT_NOTE + ' .value = the parsed value (JSON null is preserved as null — spec v0.8.0).', fails: 'Runtime error if s is not a string. Returns a Result with .ok=false and .value = an error message if s is not valid JSON (RFC 8259: no 01, .5 or raw control characters; at most 1000 levels deep), or holds a number too large to represent such as 1e999 (spec v0.35.0); that does NOT stop the script.', sample: 'res = JSON_PARSE("{\\"a\\": 1}")\nPRINT(res.ok, res.value.a)', output: 'true 1' },
            { name: 'JSON_FORMAT', sig: 'JSON_FORMAT(v)', desc: 'Serialize any value to JSON.', returns: 'A JSON string.', fails: 'None: every value can be written, since numbers are finite (spec v0.36.0).', sample: 'PRINT(JSON_FORMAT({"a": [1, 2]}))', output: '{"a":[1,2]}' },
        ]},
        { cat: 'Results', fns: [
            { name: 'FAIL', sig: 'FAIL(message)', desc: 'Raise a runtime error at the call site — the explicit escalation for errors a script decides are fatal (spec v0.10.0).', returns: 'Never returns.', fails: 'Always — that is its purpose. The script stops exactly as with any runtime error; inside a multi thread, only that thread fails.', sample: 'res = JSON_PARSE("{bad")\nif not res.ok then\n    FAIL("config parse failed: " + res.value)\nend', output: 'Runtime Error at line 3:5: config parse failed: Invalid JSON: expected object key at position 1' },
            { name: 'UNWRAP', sig: 'UNWRAP(res, [message])', desc: 'The value of an ok genuine Result; an error Result escalates like FAIL with TO_STRING(res.value), prefixed "message: " when given.', returns: 'res.value when res.ok is true.', fails: 'Runtime error when res.ok is false, or when res is not a genuine Result (script literals are not — build them with OK/ERR).', sample: 'cfg = UNWRAP(JSON_PARSE("{\\"a\\": 1}"), "config")\nPRINT(cfg.a)', output: '1' },
            { name: 'OK', sig: 'OK([value])', desc: 'Construct a genuine Result {status: "done", ok: true, value}.', returns: 'A genuine Result. Missing value → {}.', fails: 'Does not fail.', sample: 'r = OK(42)\nPRINT(r.ok, UNWRAP(r))', output: 'true 42' },
            { name: 'ERR', sig: 'ERR([value])', desc: 'Construct a genuine error Result {status: "error", ok: false, value}. value may be any type (structured errors allowed).', returns: 'A genuine Result. Missing value → {}.', fails: 'Does not fail (UNWRAP on it does).', sample: 'r = ERR("boom")\nPRINT(r.ok, r.value)', output: 'false boom' },
            { name: 'IS_RESULT', sig: 'IS_RESULT(x)', desc: 'Observe the genuine-Result origin — true only for runtime- or OK/ERR-created Results (a hand-built {status, ok, value} literal is false).', returns: 'A boolean.', fails: 'Does not fail (accepts any value).', sample: 'PRINT(IS_RESULT(OK(1)))\nPRINT(IS_RESULT({"ok": true}))', output: 'true\nfalse' },
        ]},
        { cat: 'Time', fns: [
            { name: 'SLEEP', sig: 'SLEEP(ms)', desc: 'Pause the current thread for ms milliseconds.', returns: 'The empty object {}.', fails: 'Runtime error if ms is not a number or is negative (spec v0.36.0).', sample: 'PRINT("before")\nSLEEP(300)\nPRINT("after")', output: 'before\nafter' },
            { name: 'MILTIME', sig: 'MILTIME()', desc: 'Current epoch time.', returns: 'An integer (epoch milliseconds).', fails: 'Does not fail.', sample: 'PRINT(MILTIME())', output: '1792592182371', outputNote: 'varies' },
            { name: 'DATE', sig: 'DATE()', desc: 'Current date.', returns: 'A string "YYYY-MM-DD".', fails: 'Does not fail.', sample: 'PRINT(DATE())', output: '2026-10-21', outputNote: 'varies' },
            { name: 'TIME', sig: 'TIME()', desc: 'Current time of day.', returns: 'A string "HH:MM:SS".', fails: 'Does not fail.', sample: 'PRINT(TIME())', output: '23:16:22', outputNote: 'varies' },
        ]},
        { cat: 'Threads', fns: [
            { name: 'STOP_THREAD', sig: 'STOP_THREAD(keys, [reason])', desc: 'End threads of the multi block, in a worker or a monitor (spec v0.39.0). keys is one key or an array of keys (spec v0.40.0), all stopped in the one call. One waiting for its turn under limit never starts; a running one ends at its next stop point — a SLEEP at once — after its function\'s onstop block, which runs in the function\'s scope as the stop left it. reason is the stop\'s message: onstop how do reads it as how.message.', returns: 'The empty object {}. The thread\'s entry becomes {status: "stopped", ok: false, value}: what its onstop block returned, else the stop\'s message — the reason, or who stopped it.', fails: 'Runtime error outside a multi worker or monitor, for a key that names no thread of the block, a key that is not a string or an integer, an empty array, or more than 2 arguments.', sample: 'function count() do\n    i = 0\n    loop true infinite do\n        i = i + 1\n        SLEEP(100)\n    end\n    onstop how do\n        PRINT("count:", how.message)\n        return i\n    end\nend\nfunction boss() do\n    SLEEP(250)\n    STOP_THREAD("c", "enough")\nend\nmulti r do\n    thread c: count()\n    thread b: boss()\nend\nPRINT(r.c.status, r.c.value)', output: 'count: enough\nstopped 3' },
            { name: 'KILL_THREAD', sig: 'KILL_THREAD(keys, [reason])', desc: 'End threads of the multi block as STOP_THREAD does, without their onstop blocks; a block that is running is ended too (spec v0.39.0). The entry\'s value is the stop\'s message — the reason, or who stopped it.', returns: 'The empty object {}. The entry reads "stopped", its value the stop\'s message.', fails: 'As STOP_THREAD.', sample: 'function w() do\n    SLEEP(5000)\n    onstop do\n        PRINT("not printed: KILL_THREAD runs no block")\n    end\nend\nfunction boss() do\n    SLEEP(100)\n    KILL_THREAD("w", "not needed")\nend\nmulti r do\n    thread w: w()\n    thread b: boss()\nend\nPRINT(r.w.status, r.w.value)', output: 'stopped not needed' },
            { name: 'PROGRESS', sig: 'PROGRESS(value)', desc: 'Say how far the calling thread has come (spec v0.45.0). The value — a number, a text, an object — is kept as that thread\'s progress, in place of the one before. The run page shows it in the Threads table, for the main thread too, and a monitor reads a worker\'s in its thread information, result.key.value.progress ({} until the worker gives one); nothing of it stays in the result collection. In a monitor body it is the progress of the thread that runs the multi block, so a monitor can pass on what it counted — to the run page when the main thread runs the block.', returns: 'The empty object {}.', fails: 'Runtime error unless it is given exactly one argument.', sample: 'function copy(n) do\n    loop i in [1..n] do\n        PROGRESS(i + "/" + n)\n        SLEEP(300)\n    end\n    return n\nend\nmulti r do\n    thread a: copy(3)\nmonitor 400\n    PRINT(r.a.status, r.a.value.progress)\nend', output: 'running 2/3\nrunning 3/3\ndone 3/3' },
        ]},
        { cat: 'Environment', fns: [
            { name: 'ENV', sig: 'ENV(name, [default])', desc: 'Read an environment variable.', returns: 'The variable value (string); else default; else {} when unset and no default.', fails: 'A missing variable is NOT a failure (returns default or {}). Runtime error only if name is not a string.', sample: 'PRINT(ENV("USER"))\nPRINT(ENV("REGION", "us-east-1"))', output: 'teebox\nus-east-1', outputNote: 'example' },
        ]},
        { cat: 'File I/O', fns: [
            { name: 'FILE_EXISTS', sig: 'FILE_EXISTS(path)', desc: 'Existence test.', returns: 'A boolean (true if a file or directory exists at path).', fails: 'Runtime error if path is not a string. Missing path is not a failure — it returns false.', sample: 'MKDIR("/d")\nPRINT(FILE_EXISTS("/d"))', output: 'true' },
            { name: 'FILE_INFO', sig: 'FILE_INFO(path)', desc: 'Metadata for a path.', returns: RESULT_NOTE + ' .value = {type: "file"|"dir", size, modified} — size in bytes and modified in epoch milliseconds, both integers.', fails: 'Runtime error if path is not a string. Returns .ok=false with an error message if path does not exist.', sample: 'WRITE_FILE("/d/a.txt", "hi")\nres = FILE_INFO("/d/a.txt")\nPRINT(res.value.type, res.value.size)', output: 'file 2' },
            { name: 'READ_FILE', sig: 'READ_FILE(path, [encoding])', desc: 'Read the whole file as one string (spec v0.18.0). The counterpart of WRITE_FILE; for large files use FILE_LINES (spec v0.26.0). encoding (spec v0.43.0) names the file\'s encoding when it is not UTF-8 — "EUC-KR", "CP949" (Korean as Windows writes it), "US-ASCII", "ISO-8859-1" (every byte one character: any file, byte for byte), "windows-1252" (also "UTF8", "ASCII", "LATIN1", "CP1252", "MS949"). The list is closed (spec v0.44.0): no other encoding or name is taken, so "Shift_JIS", "UTF-16" or "euckr" is an unsupported encoding.', returns: RESULT_NOTE + ' .value = the file content (content-exact).', fails: 'Returns .ok=false if the file cannot be read, if its bytes are not valid in the encoding named ("READ_FILE() cannot read \'/d/a.txt\': line 3 is not valid EUC-KR" — nothing is replaced), or if the encoding is not supported.', sample: 'WRITE_FILE("/d/a.txt", "hi\\nthere")\nres = READ_FILE("/d/a.txt")\nPRINT(res.ok, LEN(res.value))', output: 'true 8' },
            { name: 'READ_LINES', sig: 'READ_LINES(path, [start], [count], [encoding])', desc: 'Read lines (1-based start, count limit). encoding (spec v0.43.0) names the file\'s encoding when it is not UTF-8 and is always the last argument: READ_LINES(path, "EUC-KR") reads every line. See READ_FILE for the encodings.', returns: RESULT_NOTE + ' .value = an array of line strings.', fails: 'Returns .ok=false if path is missing, start/count are non-integers or < 1, a line it returns is not valid in the encoding named, or the encoding is not supported.', sample: 'WRITE_FILE("/d/a.txt", "x\\ny\\nz\\n")\nres = READ_LINES("/d/a.txt", 2, 1)\nPRINT(res.ok, res.value.1)', output: 'true y' },
            { name: 'FILE_LINES', sig: 'FILE_LINES(path, [encoding])', desc: 'The file\'s lines as an ordinary array of strings (spec v0.26.0). The file is read as the array is used: a loop goes through it line by line keeping only the current line and LEN counts without keeping, so a file of any size can be processed in a loop; using the array as a whole (an element, SLICE, SORT, PRINT, ==, ...) reads it fully first and is refused above the host\'s whole-use limit (64 MB). The array is the file as it was at the call: lines appended later are not part of it, and any other change fails the next read. Lines end at \\n, \\r\\n or \\r; a leading UTF-8 BOM is dropped. encoding (spec v0.43.0) names the file\'s encoding when it is not UTF-8; see READ_FILE.', returns: 'An array of strings — not a Result.', fails: 'Runtime error at the call if the file does not exist or cannot be read, or the encoding is not supported; at the use if the file changed since the call, holds a line that is not valid in its encoding or a line over 16 MB, or is too large to use as a whole.', sample: 'WRITE_LINES("/d/a.txt", ["name,age", "Alice,30", "Bob,25"])\nloop n, line in FILE_LINES("/d/a.txt") do\n    if n == 1 then continue end\n    PRINT(n, line)\nend', output: '2 Alice,30\n3 Bob,25' },
            { name: 'READ_JSON_FILE', sig: 'READ_JSON_FILE(path)', desc: 'Read a JSON file and parse it in one call (spec v0.18.0). Same conversion as JSON_PARSE; a leading UTF-8 BOM is ignored. Replaces the READ_LINES + JOIN + JSON_PARSE idiom.', returns: RESULT_NOTE + ' .value = the parsed value (object, array, or scalar; JSON null preserved).', fails: 'Runtime error if path is not a string. Returns .ok=false if the file cannot be read, its content is not valid JSON, or it holds a number too large to represent such as 1e999 (spec v0.35.0); that does NOT stop the script.', sample: 'WRITE_FILE("/d/cfg.json", "{\\"port\\": 8080}")\nres = READ_JSON_FILE("/d/cfg.json")\nPRINT(res.ok, res.value.port)', output: 'true 8080' },
            { name: 'WRITE_FILE', sig: 'WRITE_FILE(path, content, [encoding])', desc: 'Write a string to a file (overwrite), as UTF-8 or in the encoding named (spec v0.43.0; see READ_FILE): WRITE_FILE(path, text, "EUC-KR").', returns: RESULT_NOTE + ' .value = {} on success.', fails: 'Runtime error if path, content or encoding is not a string. Returns .ok=false with an error message if the write fails (e.g. bad path / permission on a real host), the text holds a character the encoding has no bytes for ("WRITE_FILE() cannot write \'/d/a.txt\': \'한\' (U+D55C) is not in ISO-8859-1" — nothing is written), or the encoding is not supported.', sample: 'res = WRITE_FILE("/d/a.txt", "hello")\nPRINT(res.ok)', output: 'true' },
            { name: 'WRITE_JSON_FILE', sig: 'WRITE_JSON_FILE(path, value)', desc: 'Serialize value as JSON (same output as JSON_FORMAT) and write it with a trailing newline, overwriting (spec v0.18.0). The counterpart of READ_JSON_FILE \u2014 the round-trip is lossless, null included.', returns: RESULT_NOTE + ' .value = {} on success.', fails: 'Runtime error if path is not a string. Returns .ok=false if the write fails.', sample: 'WRITE_JSON_FILE("/d/cfg.json", {"port": 8080})\nPRINT(READ_JSON_FILE("/d/cfg.json").value.port)', output: '8080' },
            { name: 'WRITE_LINES', sig: 'WRITE_LINES(path, lines, [encoding])', desc: 'Write an array of strings as lines, as UTF-8 or in the encoding named (spec v0.43.0; see READ_FILE).', returns: RESULT_NOTE + ' .value = {} on success.', fails: 'Runtime error if path or encoding is not a string, or lines is not an array of strings. Returns .ok=false if the write fails, a line holds a character the encoding has no bytes for (nothing is written), or the encoding is not supported.', sample: 'WRITE_LINES("/d/a.txt", ["one", "two"])\nres = READ_LINES("/d/a.txt")\nPRINT(LEN(res.value))', output: '2' },
            { name: 'APPEND_FILE', sig: 'APPEND_FILE(path, content, [encoding])', desc: 'Append a string to a file, as UTF-8 or in the encoding named (spec v0.43.0; see READ_FILE).', returns: RESULT_NOTE + ' .value = {} on success.', fails: 'Runtime error if path, content or encoding is not a string. Returns .ok=false if the append fails, the text holds a character the encoding has no bytes for (nothing is appended), or the encoding is not supported.', sample: 'WRITE_FILE("/d/a.txt", "a\\n")\nAPPEND_FILE("/d/a.txt", "b\\n")\nPRINT(LEN(READ_LINES("/d/a.txt").value))', output: '2' },
            { name: 'MKDIR', sig: 'MKDIR(path)', desc: 'Create a directory (including parents).', returns: RESULT_NOTE + ' .value = {} on success.', fails: 'Runtime error if path is not a string. Returns .ok=false if creation fails on a real host.', sample: 'res = MKDIR("/a/b/c")\nPRINT(res.ok, FILE_EXISTS("/a/b/c"))', output: 'true true' },
            { name: 'LIST_DIR', sig: 'LIST_DIR(path, [pattern], [options])', desc: 'List directory entries. Hidden ones, whose names start with a dot, are left out unless the options ask for them (spec v0.46.0; they were always listed before). A link is listed as the file or directory it points to; a link that cannot be followed (its target is missing or inaccessible, or links loop) is listed as type "link" with size 0 instead of failing the call (spec v0.27.0). pattern is a glob over entry names: * any run of characters, ? one character, [abc] [a-z] [!abc], {csv,txt}; \\ makes the next character literal. It can hold several patterns separated by , or ; (spec v0.42.0) — "*.txt, *.png" keeps the entries that match any one of them; spaces next to a separator are ignored, and \\, or \\; matches the character itself. options (spec v0.46.0) is an object, always the last argument, so it needs no pattern before it: LIST_DIR(path, {"type": "dir"}). type keeps the entries of that type — "file", "dir" or "link", or several separated by commas, "dir, file" — and hidden: true lists the hidden entries too.', returns: RESULT_NOTE + ' .value = an array of {name, type, size}, sorted by name; type is "file", "dir" or "link", and size is 0 for a directory or link.', fails: 'Returns .ok=false if path does not exist, is not a directory or cannot be read (the message names the reason, e.g. No such file or directory: /d), or if the pattern is empty, contains / or is malformed, or one of several is empty, or if the options name an option or a type there is none of. A pattern that matches nothing gives an empty array.', sample: 'WRITE_FILE("/d/a.txt", "x")\nWRITE_FILE("/d/.b.txt", "y")\nWRITE_FILE("/d/c.png", "z")\nMKDIR("/d/sub")\nPRINT(LEN(LIST_DIR("/d", "*.txt, *.png").value))\nPRINT(LEN(LIST_DIR("/d", "*.txt, *.png", {"hidden": true}).value))\nPRINT(LIST_DIR("/d", {"type": "dir"}).value)', output: '2\n3\n[ { "name": \'sub\', "type": \'dir\', "size": 0 } ]' },
            { name: 'LIST_DIR_NAMES', sig: 'LIST_DIR_NAMES(path, [pattern], [options])', desc: 'The name and own type of each entry, sorted (spec v0.28.0; the names alone in v0.27.0). No link is followed: every link is type "link", whatever it points to, so it is much faster than LIST_DIR on a large directory or one full of links. pattern and options work as in LIST_DIR; type is the entry\'s own, so {"type": "file"} leaves out a link to a file and {"type": "file, link"} keeps both.', returns: RESULT_NOTE + ' .value = an array of {name, type}, sorted by name; type is "file", "dir" or "link".', fails: 'Same as LIST_DIR.', sample: 'WRITE_FILE("/d/a.txt", "x")\nWRITE_FILE("/d/b.csv", "y")\nMKDIR("/d/sub")\nloop e in LIST_DIR_NAMES("/d").value do\n    PRINT(e.name, e.type)\nend\nPRINT(LIST_DIR_NAMES("/d", "*.csv").value)', output: 'a.txt file\nb.csv file\nsub dir\n[ { "name": \'b.csv\', "type": \'file\' } ]' },
            { name: 'DELETE_FILE', sig: 'DELETE_FILE(path)', desc: 'Delete a single file.', returns: RESULT_NOTE + ' .value = {} on success.', fails: 'Runtime error if path is not a string. Returns .ok=false if path does not exist, or is a directory (directories are rejected).', sample: 'WRITE_FILE("/d/a.txt", "x")\nres = DELETE_FILE("/d/a.txt")\nPRINT(res.ok, FILE_EXISTS("/d/a.txt"))', output: 'true false' },
        ]},
        { cat: 'Shell', fns: [
            { name: 'SHELL', sig: 'SHELL(cmd) | SHELL(ctx, cmd)', desc: 'Run a shell command via the host TaskRunner.', returns: RESULT_NOTE + ' On exit code 0, .value = the command stdout.', fails: 'A non-zero exit returns .ok=false with the output in .value — e.g. cat on a missing file, false, or an unknown command ("... command not found").', sample: 'res = SHELL("echo hello")\nPRINT(res.ok, res.value)', output: 'true hello' },
            { name: 'SHELL_CTX', sig: 'SHELL_CTX(cwd, [env])', desc: 'Create a shell context (working dir + env) to pass to SHELL. Pass the Result directly — SHELL auto-unwraps it.', returns: RESULT_NOTE + ' .value = a context object {cwd, env}.', fails: 'Runtime error if cwd is not a string. Returns .ok=false if the directory does not exist or env is not an object.', sample: 'ctx = SHELL_CTX("/work")\nres = SHELL(ctx, "cat a.txt")\nPRINT(res.value)', output: 'hi', outputNote: 'example' },
        ]},
        { cat: 'HTTP', fns: [
            { name: 'HTTP_GET', sig: 'HTTP_GET(url, [options])', desc: 'HTTP GET. options = {headers, timeout}.', returns: RESULT_NOTE + ' .value = {status, body, headers}. .ok is true only for a 2xx status.', fails: 'A 4xx/5xx keeps the full .value with .ok=false. A transport failure (bad URL/DNS/connect/timeout) gives .ok=false with .value = {status:0, body:<message>, headers:{}}.', sample: 'res = HTTP_GET("http://api/data")\nPRINT(res.ok, res.value.status)\nPRINT(res.value.body)', output: 'true 200\n{"method":"GET","url":"http://api/data"}', outputNote: 'example' },
            { name: 'HTTP_POST', sig: 'HTTP_POST(url, body, [options])', desc: 'HTTP POST. A string body is sent as-is; an object/array body is serialized to JSON. options = {headers, timeout}.', returns: RESULT_NOTE + ' .value = {status, body, headers}, .ok = 2xx.', fails: 'Non-2xx -> .ok=false (value retained). Transport failure -> .ok=false, .value.status=0.', sample: 'data = {"test": "ok"}\nopts = {"headers": {"Content-Type": "application/json"}}\nres = HTTP_POST("http://api/submit", data, opts)\nPRINT(res.ok, res.value.body)', output: 'true {"method":"POST","url":"http://api/submit","received":"{\\"test\\":\\"ok\\"}"}', outputNote: 'example' },
            { name: 'HTTP', sig: 'HTTP(method, url, [options])', desc: 'General request for any method (PUT/DELETE/PATCH/...). options = {headers, timeout, body}.', returns: RESULT_NOTE + ' .value = {status, body, headers}, .ok = 2xx.', fails: 'Same as HTTP_GET: non-2xx -> .ok=false; transport failure -> .value.status=0.', sample: 'opts = {"headers": {"X-Token": "abc"}}\nres = HTTP("GET", "http://api/me", opts)\nPRINT(res.value.status)', output: '200', outputNote: 'example' },
        ]},
        // TeeBox-only host builtins (registered by ScriptExecutor; not part of the ProperTee language,
        // so this category does not exist in the playground catalog above).
        { cat: 'TeeBox Host', fns: [
            { name: 'SHELL_HOST', sig: 'SHELL_HOST(host, [options])', desc: 'Make SHELL run its command on another Unix host, where a TeeBox shell worker runs: SHELL(cmd, SHELL_HOST("node1")). host is one of the names in propertee.teebox.shellHosts (none by default). options = {cwd, env, timeout}: cwd is an absolute path on that host, env an object of environment variables, timeout in milliseconds — a command that runs longer is not stopped, only marked as over its time in the task list.', returns: 'An options object to pass to SHELL (not a Result).', fails: 'Runtime error (stops the script) if host is not a valid host name, options is not an object, cwd is not an absolute path, env is not an object, timeout is not a number, or options has any other key. A host that is not configured, or one whose worker does not answer, makes the SHELL call return .ok=false.', sample: 'res = SHELL("hostname", SHELL_HOST("node1"))\nPRINT(res.ok, res.value)', output: 'true node1', outputNote: 'example' },
            { name: 'STREAM_FILE', sig: 'STREAM_FILE(path, [contentType])', desc: 'Return a large file as the run result without loading it into memory: yields a small stream descriptor; clients fetch the bytes via GET .../runs/{id}/result-stream. Use as the script\'s return value.', returns: 'A raw stream descriptor object (not a Result) carrying {contentType, size}.', fails: 'Runtime error (stops the script) if the path is not an existing file inside the allowed stream roots (propertee.teebox.streamRoots, default = the TeeBox data dir).', sample: 'return STREAM_FILE("/data/report.pdf", "application/pdf")', output: '{"stream": true, "contentType": "application/pdf", "size": 2048}', outputNote: 'example' },
            { name: 'THUMBNAIL', sig: 'THUMBNAIL(srcPath, destPath, maxWidth, [maxHeight])', desc: 'Scale an image (anything ImageIO reads) to fit the bounds, preserving aspect ratio (never upscales), and write a PNG. Runs off the cooperative baton, so it never stalls concurrent multi workers.', returns: RESULT_NOTE + ' .value = {path, width, height}.', fails: 'Returns .ok=false for a missing/unreadable image, bad arguments, or a path outside the allowed stream roots (same policy as STREAM_FILE).', sample: 'res = THUMBNAIL("/data/in.png", "/data/thumb.png", 320)\nPRINT(res.ok, res.value.width)', output: 'true 320', outputNote: 'example' },
        ]},
    ];
    // outputNote: the shown output changes from run to run, or depends on the server and its files.
    var OUTPUT_NOTES = { varies: 'varies per run', example: 'example — depends on the environment' };
    var FN_INDEX = {};
    BUILTIN_DOCS.forEach(function (g) { g.fns.forEach(function (f) { FN_INDEX[f.name] = f; }); });

    // ---- editor wiring (generalized for multiple textareas) ----

    function lineNumbers(code) {
        var n = code.split('\n').length, s = '1';
        for (var i = 2; i <= n; i++) s += '\n' + i;
        return s;
    }

    // TeeBox addition: every edit the editor makes itself (indent, auto-indent, comment toggle,
    // overwrite, Delete, Insert from the reference panel) goes through the browser's own editing
    // command, so it lands in the textarea's undo history like typing does — assigning ta.value
    // instead would drop or scramble that history. The command fires the input event (which
    // re-highlights). Where the browser lacks the command the edit still happens, without undo.
    function replaceRange(ta, start, end, text) {
        if (start === end && !text) return;   // 'delete' on an empty range would be a Backspace
        ta.focus();
        ta.setSelectionRange(start, end);
        if (!runCommand(text ? 'insertText' : 'delete', text)) {
            ta.setRangeText(text, start, end, 'end');
            ta.dispatchEvent(new Event('input'));
        }
    }

    // Chrome runs a multi-line insert (and its undo) line by line, with an input event for each
    // line: the editor re-highlights once, after the command, instead of on every one of them.
    function runCommand(name, value) {
        var target = document.activeElement;
        if (target) target.ptCommand = true;
        try {
            return document.execCommand(name, false, value) === true;
        } catch (e) {
            return false;
        } finally {
            if (target) {
                target.ptCommand = false;
                if (target.ptEditor) target.ptEditor.refresh();
            }
        }
    }

    function insertAtCursor(ta, text) {
        if (ta.readOnly) return;
        replaceRange(ta, ta.selectionStart, ta.selectionEnd, text);
    }

    function lineStartOf(value, pos) {
        return pos === 0 ? 0 : value.lastIndexOf('\n', pos - 1) + 1;
    }

    function lineEndOf(value, pos) {
        var end = value.indexOf('\n', pos);
        return end === -1 ? value.length : end;
    }

    // UTF-16 units of the character at pos (2 for a surrogate pair).
    function charLength(value, pos) {
        var code = value.charCodeAt(pos);
        return code >= 0xD800 && code <= 0xDBFF && pos + 1 < value.length ? 2 : 1;
    }

    // A letter key, also when a non-Latin layout (Korean, ...) is active: then e.key is that
    // layout's character and e.code still names the physical key.
    function isLetter(e, letter) {
        var key = (e.key || '').toLowerCase();
        return key === letter || (/[^\x00-\x7f]/.test(key) && e.code === 'Key' + letter.toUpperCase());
    }

    // The Insert key. macOS reports a PC keyboard's Insert key as its Help key: Chrome then sends
    // key 'Help' with code 'Insert', Safari key 'Help'. (Apple keyboards have no Insert key.)
    function isInsertKey(e) {
        return e.key === 'Insert' || e.key === 'Help' || e.code === 'Insert';
    }

    // TeeBox addition — Home / End: macOS only scrolls a textarea on these keys, so the editor moves
    // the caret itself, the same on every platform. Home goes to the line's first non-blank
    // character, or to the line start when already there; End goes to the line end; with Ctrl (or
    // Cmd) they go to the start / end of the whole source; Shift extends the selection.
    function moveHomeEnd(e, ta) {
        var value = ta.value;
        var backward = ta.selectionDirection === 'backward';
        var anchor = backward ? ta.selectionEnd : ta.selectionStart;
        var focus = backward ? ta.selectionStart : ta.selectionEnd;
        var target;
        if (e.ctrlKey || e.metaKey) {
            target = e.key === 'Home' ? 0 : value.length;
        } else if (e.key === 'End') {
            target = lineEndOf(value, focus);
        } else {
            var start = lineStartOf(value, focus);
            var first = start + value.substring(start, lineEndOf(value, focus)).match(/^[ \t]*/)[0].length;
            target = focus === first ? start : first;
        }
        if (e.shiftKey) {
            ta.setSelectionRange(Math.min(anchor, target), Math.max(anchor, target),
                target < anchor ? 'backward' : 'forward');
        } else {
            ta.setSelectionRange(target, target);
        }
    }

    // TeeBox addition — Delete, Insert (overwrite) and undo / redo; true when the key was taken.
    // Insert switches overwrite mode (browsers have none): a typed character then replaces the one
    // after the caret instead of pushing it right — except at a line end, or over a selection.
    // Undo is Ctrl+Z / Cmd+Z; redo is Ctrl+Y, Ctrl+Shift+Z or Cmd+Shift+Z — the same history as the
    // browser's own undo; where the browser cannot run it, the key keeps its native meaning.
    function handleEditKey(e, ta, state) {
        var plain = !e.ctrlKey && !e.metaKey && !e.altKey;
        if (isInsertKey(e) && plain && !e.shiftKey) {
            e.preventDefault();
            state.setOverwrite(!state.overwrite);
            return true;
        }
        if (e.key === 'Delete' && plain && !e.shiftKey) {
            e.preventDefault();
            if (!runCommand('forwardDelete')) {
                var from = ta.selectionStart, to = ta.selectionEnd;
                if (from === to && to < ta.value.length) to += charLength(ta.value, to);
                replaceRange(ta, from, to, '');
            }
            return true;
        }
        var undo = (e.ctrlKey || e.metaKey) && !e.altKey && !e.shiftKey && isLetter(e, 'z');
        var redo = ((e.ctrlKey || e.metaKey) && !e.altKey && e.shiftKey && isLetter(e, 'z'))
            || (e.ctrlKey && !e.metaKey && !e.altKey && !e.shiftKey && isLetter(e, 'y'));
        if (undo || redo) {
            if (runCommand(undo ? 'undo' : 'redo')) e.preventDefault();
            return true;
        }
        if (state.overwrite && plain && e.key.length === 1) {
            var at = ta.selectionStart, value = ta.value;
            if (at === ta.selectionEnd && at < value.length && value.charAt(at) !== '\n') {
                e.preventDefault();
                replaceRange(ta, at, at + charLength(value, at), e.key);
            }
            return true;
        }
        return false;
    }

    // TeeBox addition — line edits over a selection: indent, outdent, comment toggle and beautify.
    var INDENT = '    ';

    // The lines a selection touches, from the start of its first line to the end of its last; a
    // selection ending right after a line break does not take in the next line.
    function touchedLines(value, start, end) {
        var from = lineStartOf(value, start);
        var stop = end > start && value.charAt(end - 1) === '\n' ? end - 1 : end;
        return { start: from, end: lineEndOf(value, Math.max(from, stop)) };
    }

    function indentLength(line) {
        return line.match(/^[ \t]*/)[0].length;
    }

    // Rewrite the lines of range as one edit (one undo step). edit(line, index) returns null or
    // {at, remove, insert[, trimEnd]}: replace `remove` characters at column `at` with `insert`
    // (trimEnd also drops trailing blanks). Only the changed lines are replaced and the scroll
    // position is kept, so the view does not jump. Afterwards wholeLines selects the lines of
    // range; otherwise the selection stays on its characters. False when nothing changes.
    function rewriteLines(ta, range, edit, wholeLines) {
        var value = ta.value;
        var lines = value.substring(range.start, range.end).split('\n');
        var marks = [ta.selectionStart, ta.selectionEnd];
        var moved = marks.slice();
        var out = [];
        var oldStart = range.start, newStart = range.start;
        for (var i = 0; i < lines.length; i++) {
            var line = lines[i], change = edit(line, i), next = line;
            if (change) {
                next = line.substring(0, change.at) + change.insert + line.substring(change.at + change.remove);
                if (change.trimEnd) next = next.replace(/[ \t]+$/, '');
            }
            for (var m = 0; m < marks.length; m++) {
                var col = marks[m] - oldStart;
                if (col < 0 || col > line.length) continue;
                if (change) {
                    if (col >= change.at + change.remove) {
                        col += change.insert.length - change.remove;
                    } else if (col > change.at) {
                        col = change.at + change.insert.length;
                    }
                }
                moved[m] = newStart + Math.min(col, next.length);
            }
            out.push(next);
            oldStart += line.length + 1;
            newStart += next.length + 1;
        }
        var first = 0, last = lines.length - 1;
        while (first <= last && out[first] === lines[first]) first++;
        if (first > last) return false;
        while (out[last] === lines[last]) last--;
        var from = range.start;
        for (var k = 0; k < first; k++) from += lines[k].length + 1;
        var top = ta.scrollTop, left = ta.scrollLeft;
        replaceRange(ta, from, from + lines.slice(first, last + 1).join('\n').length,
            out.slice(first, last + 1).join('\n'));
        ta.scrollTop = top;
        ta.scrollLeft = left;
        // The browser fires no scroll event when the position ends where it was (Chrome clears the
        // replaced lines first, scrolling to the top), so tell the editor to line up its layers.
        ta.dispatchEvent(new Event('scroll'));
        if (wholeLines) ta.setSelectionRange(range.start, range.start + out.join('\n').length);
        else ta.setSelectionRange(moved[0], moved[1]);
        return true;
    }

    // The indent level beautify gives each line of a source: blocks open at `then` / `do` and close
    // at `end`; `else`, `elseif` and `monitor` sit at their block's level; a line inside unclosed
    // brackets ( [ { goes one level deeper than the line that opened the innermost one. Strings
    // and comments are skipped. keep marks a line that starts inside a string (its blanks are part
    // of the string) or a block comment: beautify leaves those lines as they are.
    function indentLevels(value) {
        var lines = value.split('\n');
        var result = [];
        var depth = 0, open = [];   // open: for each unclosed bracket, the level of its line
        var inString = false, inComment = false;
        function contentLevel() {
            return open.length ? open[open.length - 1] + 1 : depth;
        }
        for (var ln = 0; ln < lines.length; ln++) {
            var text = lines[ln];
            var info = { keep: inString || inComment, level: null, endsInString: false };
            for (var i = 0; i < text.length; i++) {
                var c = text.charAt(i);
                if (inString) {
                    if (c === '\\') i++;
                    else if (c === '"') inString = false;
                    continue;
                }
                if (inComment) {
                    if (c === '*' && text.charAt(i + 1) === '/') { inComment = false; i++; }
                    continue;
                }
                if (c === ' ' || c === '\t' || c === ';') continue;
                if (c === '/' && text.charAt(i + 1) === '/') break;
                if (c === '/' && text.charAt(i + 1) === '*') { inComment = true; i++; continue; }
                var word = /[A-Za-z_]/.test(c) ? text.substring(i).match(/^[A-Za-z_][A-Za-z0-9_]*/)[0] : null;
                if (word) i += word.length - 1;
                // The line's level is taken at its first token: a line starting with end / elseif
                // / else / monitor sits one block out, one starting with a closing bracket at the
                // level of the line that opened it.
                if (word === 'end' || word === 'elseif') {
                    depth = Math.max(0, depth - 1);
                } else if (c === ')' || c === ']' || c === '}') {
                    var opener = open.pop();
                    if (info.level === null && opener !== undefined) info.level = opener;
                } else if (word === 'else' || word === 'monitor') {
                    if (info.level === null) info.level = Math.max(0, depth - 1);
                } else {
                    if (info.level === null) info.level = contentLevel();
                    if (word === 'then' || word === 'do') depth++;
                    else if (c === '(' || c === '[' || c === '{') open.push(info.level);
                    else if (c === '"') inString = true;
                }
            }
            if (info.level === null) info.level = contentLevel();
            info.endsInString = inString;
            result.push(info);
        }
        return result;
    }

    // Tab / Shift+Tab: over several lines indent / outdent each of them (an empty line stays
    // empty); Tab otherwise types the indent, Shift+Tab outdents the caret's line.
    function indentKey(e, ta) {
        var start = ta.selectionStart, end = ta.selectionEnd, value = ta.value;
        var several = value.substring(start, end).indexOf('\n') !== -1;
        if (!e.shiftKey && !several) {
            replaceRange(ta, start, end, INDENT);
            return;
        }
        rewriteLines(ta, touchedLines(value, start, end), function (line) {
            if (!e.shiftKey) return line ? { at: 0, remove: 0, insert: INDENT } : null;
            var n = line.charAt(0) === '\t' ? 1 : line.match(/^ {0,4}/)[0].length;
            return n ? { at: 0, remove: n, insert: '' } : null;
        }, several);
    }

    // Ctrl/Cmd+/: when every non-blank touched line is a // comment, uncomment them; otherwise put
    // "// " in front of each, lined up at the shallowest indent. A lone blank line gets one too.
    function commentKey(ta) {
        var start = ta.selectionStart, end = ta.selectionEnd, value = ta.value;
        var several = value.substring(start, end).indexOf('\n') !== -1;
        var range = touchedLines(value, start, end);
        var lines = value.substring(range.start, range.end).split('\n');
        var code = lines.filter(function (line) { return /\S/.test(line); });
        if (code.length && code.every(function (line) { return /^\s*\/\//.test(line); })) {
            rewriteLines(ta, range, function (line) {
                var m = line.match(/^(\s*)\/\/ ?/);
                return m ? { at: m[1].length, remove: m[0].length - m[1].length, insert: '' } : null;
            }, several);
            return;
        }
        var column = Math.min.apply(null, (code.length ? code : lines).map(indentLength));
        rewriteLines(ta, range, function (line) {
            return /\S/.test(line) || !several ? { at: column, remove: 0, insert: '// ' } : null;
        }, several);
    }

    // Shift+Alt+F (Shift+Option+F on a Mac): re-indent the selected lines, or the whole source,
    // by block structure (indentLevels) and drop trailing blanks. Text within a line is not
    // touched, nor a line that starts inside a string or block comment.
    function beautifyKey(ta) {
        var start = ta.selectionStart, end = ta.selectionEnd, value = ta.value;
        var range = start === end ? { start: 0, end: value.length } : touchedLines(value, start, end);
        var levels = indentLevels(value);
        var first = value.substring(0, range.start).split('\n').length - 1;
        rewriteLines(ta, range, function (line, i) {
            var info = levels[first + i];
            if (info.keep) return null;
            // A blank line ends up empty: trimEnd drops the indent again.
            return { at: 0, remove: indentLength(line), insert: new Array(info.level + 1).join(INDENT),
                trimEnd: !info.endsInString };
        }, start !== end);
    }

    // Home/End everywhere (also read-only); then Delete / Insert / undo / redo / overwrite; then
    // Tab indent / Shift-Tab outdent / Enter auto-indent / Ctrl-slash comment toggle / Shift-Alt-F
    // beautify. Keys typed while an input method (Korean, ...) is composing stay with it, except
    // Tab/Enter as before.
    function handleKey(e, ta, state) {
        var composing = e.isComposing || e.keyCode === 229;
        if ((e.key === 'Home' || e.key === 'End') && !e.altKey && !composing) {
            e.preventDefault();
            moveHomeEnd(e, ta);
            state.revealCaret();
            return;
        }
        if (ta.readOnly) return;
        if (!composing && handleEditKey(e, ta, state)) return;
        if (e.key === 'Tab') {
            e.preventDefault();
            indentKey(e, ta);
        } else if (e.key === 'Enter') {
            var s = ta.selectionStart, val = ta.value;
            var currentLine = val.substring(0, s).split('\n').pop();
            var indent = currentLine.match(/^\s*/)[0];
            var trimmed = currentLine.trim();
            var shouldIndent = ['then', 'do', 'else'].some(function (kw) { return trimmed.endsWith(kw); });
            if (shouldIndent || indent.length > 0) {
                e.preventDefault();
                replaceRange(ta, s, ta.selectionEnd, '\n' + (shouldIndent ? indent + '    ' : indent));
            }
        } else if (e.key === '/' && (e.ctrlKey || e.metaKey)) {
            e.preventDefault();
            commentKey(ta);
        } else if (e.shiftKey && e.altKey && !e.ctrlKey && !e.metaKey && isLetter(e, 'f')) {
            e.preventDefault();
            beautifyKey(ta);
        }
    }

    function upgrade(ta) {
        if (ta.ptUpgraded) return;
        ta.ptUpgraded = true;
        ta.classList.remove('pt-editor-fallback');
        ta.classList.add('pt-editor-input');
        ta.setAttribute('spellcheck', 'false');
        ta.setAttribute('wrap', 'off');

        var row = document.createElement('div');
        row.className = 'pt-editor-row';
        var breakpointMode = ta.hasAttribute('data-pt-breakpoints');
        var editor = document.createElement('div'); editor.className = 'pt-editor';
        if (breakpointMode) editor.classList.add('pt-editor-breakpoint-mode');
        var gutter = document.createElement('div'); gutter.className = 'pt-editor-lines'; gutter.textContent = '1';
        var bodyEl = document.createElement('div'); bodyEl.className = 'pt-editor-body';
        var markers = document.createElement('div'); markers.className = 'pt-editor-markers'; markers.setAttribute('aria-hidden', 'true');
        var debugMarker = document.createElement('div'); debugMarker.className = 'pt-editor-debug-line';
        var errorMarker = document.createElement('div'); errorMarker.className = 'pt-editor-error-line';
        var syntax = document.createElement('pre'); syntax.className = 'pt-editor-syntax'; syntax.setAttribute('aria-hidden', 'true');
        var modeBadge = document.createElement('div'); modeBadge.className = 'pt-editor-mode'; modeBadge.textContent = 'OVR';
        modeBadge.title = 'Overwrite mode: typing replaces the character after the caret. Press Insert to switch back.';

        ta.parentNode.insertBefore(row, ta);
        row.appendChild(editor);
        editor.appendChild(gutter);
        editor.appendChild(bodyEl);
        bodyEl.appendChild(markers);
        markers.appendChild(debugMarker);
        markers.appendChild(errorMarker);
        bodyEl.appendChild(syntax);
        bodyEl.appendChild(ta);
        editor.appendChild(modeBadge);

        var breakpointLines = [];
        var debugLine = null;
        var errorLine = null;

        function normalizedLines(lines) {
            var seen = {}, result = [];
            for (var i = 0; i < (lines || []).length; i++) {
                var n = Number(lines[i]);
                if (n > 0 && n % 1 === 0 && !seen[n]) {
                    seen[n] = true;
                    result.push(n);
                }
            }
            result.sort(function (a, b) { return a - b; });
            return result;
        }
        function hasBreakpoint(line) {
            return breakpointLines.indexOf(line) !== -1;
        }
        function renderGutter() {
            if (!breakpointMode) {
                gutter.textContent = lineNumbers(ta.value);
                return;
            }
            var count = ta.value.split('\n').length;
            var fragment = document.createDocumentFragment();
            for (var i = 1; i <= count; i++) {
                var line = document.createElement('span');
                line.textContent = String(i);
                line.setAttribute('data-line', String(i));
                if (hasBreakpoint(i)) line.classList.add('pt-line-breakpoint');
                if (debugLine === i) line.classList.add('pt-line-debug');
                if (errorLine === i) line.classList.add('pt-line-error');
                fragment.appendChild(line);
            }
            gutter.textContent = '';
            gutter.appendChild(fragment);
        }
        function updateLineMarker(marker, line) {
            if (!line) {
                marker.style.display = 'none';
                return;
            }
            var style = window.getComputedStyle(ta);
            var lineHeight = parseFloat(style.lineHeight) || 22;
            var paddingTop = parseFloat(style.paddingTop) || 0;
            // The stylesheet default is display:none. Assigning '' merely removes the inline
            // declaration and exposes that default again, so the gutter changed while the code-row
            // marker stayed permanently hidden. Explicit block is the visible state.
            marker.style.display = 'block';
            marker.style.height = lineHeight + 'px';
            marker.style.top = (paddingTop + ((line - 1) * lineHeight) - ta.scrollTop) + 'px';
        }
        function updateLineMarkers() {
            updateLineMarker(debugMarker, debugLine);
            updateLineMarker(errorMarker, errorLine);
        }
        function syncScroll() {
            syntax.scrollTop = ta.scrollTop; syntax.scrollLeft = ta.scrollLeft;
            gutter.scrollTop = ta.scrollTop;
            updateLineMarkers();
        }
        function refresh() {
            syntax.innerHTML = highlightSyntax(ta.value);
            renderGutter();
            syncScroll();
        }
        function revealLine(line) {
            var style = window.getComputedStyle(ta);
            var lineHeight = parseFloat(style.lineHeight) || 22;
            var paddingTop = parseFloat(style.paddingTop) || 0;
            var top = paddingTop + ((line - 1) * lineHeight);
            var bottom = top + lineHeight;
            if (top < ta.scrollTop) {
                ta.scrollTop = Math.max(0, top - lineHeight);
            } else if (bottom > ta.scrollTop + ta.clientHeight) {
                ta.scrollTop = Math.max(0, bottom - ta.clientHeight + lineHeight);
            }
            syncScroll();
        }
        var api = {
            setBreakpoints: function (lines) {
                breakpointLines = normalizedLines(lines);
                renderGutter();
            },
            getBreakpoints: function () {
                return breakpointLines.slice();
            },
            setDebugLine: function (line, reveal) {
                var n = Number(line);
                debugLine = n > 0 && n % 1 === 0 ? n : null;
                renderGutter();
                updateLineMarkers();
                if (debugLine && reveal) revealLine(debugLine);
            },
            setErrorLine: function (line, reveal) {
                var n = Number(line);
                errorLine = n > 0 && n % 1 === 0 ? n : null;
                renderGutter();
                updateLineMarkers();
                if (errorLine && reveal) revealLine(errorLine);
            },
            setReadOnly: function (readOnly) {
                ta.readOnly = !!readOnly;
            },
            refresh: refresh
        };
        ta.ptEditor = api;
        ta.addEventListener('input', function () { if (!ta.ptCommand) refresh(); });
        ta.addEventListener('scroll', syncScroll);
        // Debug consoles switch between editable PAUSED/ENDED and locked RUNNING states without
        // rebuilding the editor. Keep the key handler installed and let handleKey honor the live
        // textarea.readOnly property.
        // setSelectionRange does not scroll the textarea (not sideways, at least), so after Home/End
        // bring the caret into view: its line from the line height, its column by measuring the
        // text before it in the editor's font.
        var measureContext = null;
        function textWidth(text, style) {
            if (!measureContext) measureContext = document.createElement('canvas').getContext('2d');
            if (!measureContext) return text.length * 8;
            measureContext.font = style.fontStyle + ' ' + style.fontWeight + ' ' + style.fontSize + ' ' + style.fontFamily;
            var expanded = '';
            for (var i = 0; i < text.length; i++) {
                expanded += text.charAt(i) === '\t' ? '    '.substring(expanded.length % 4) : text.charAt(i);
            }
            return measureContext.measureText(expanded).width;
        }
        function revealCaret() {
            var style = window.getComputedStyle(ta);
            var lineHeight = parseFloat(style.lineHeight) || 22;
            var paddingTop = parseFloat(style.paddingTop) || 0;
            var paddingRight = parseFloat(style.paddingRight) || 0;
            var before = ta.value.substring(0, ta.selectionDirection === 'backward' ? ta.selectionStart : ta.selectionEnd);
            var lines = before.split('\n');
            var top = paddingTop + (lines.length - 1) * lineHeight;
            if (top < ta.scrollTop) {
                ta.scrollTop = Math.max(0, top - paddingTop);
            } else if (top + lineHeight > ta.scrollTop + ta.clientHeight) {
                ta.scrollTop = top + lineHeight + paddingTop - ta.clientHeight;
            }
            var x = (parseFloat(style.paddingLeft) || 0) + textWidth(lines[lines.length - 1], style);
            if (x < ta.scrollLeft) {
                ta.scrollLeft = Math.max(0, x - paddingRight);
            } else if (x > ta.scrollLeft + ta.clientWidth - paddingRight) {
                ta.scrollLeft = x - ta.clientWidth + 2 * paddingRight;
            }
            syncScroll();
        }
        var keyState = {
            revealCaret: revealCaret,
            overwrite: false,
            setOverwrite: function (on) {
                keyState.overwrite = on;
                editor.classList.toggle('pt-editor-overwrite', on);
            }
        };
        ta.addEventListener('keydown', function (e) { handleKey(e, ta, keyState); });
        if (breakpointMode) {
            gutter.addEventListener('click', function (e) {
                var target = e.target;
                if (!target || !target.getAttribute) return;
                var line = parseInt(target.getAttribute('data-line'), 10);
                if (!(line > 0)) return;
                var index = breakpointLines.indexOf(line);
                if (index === -1) breakpointLines.push(line); else breakpointLines.splice(index, 1);
                breakpointLines.sort(function (a, b) { return a - b; });
                renderGutter();
                ta.dispatchEvent(new CustomEvent('pt-breakpoints-change', {
                    detail: { lines: breakpointLines.slice() }
                }));
            });
        }
        refresh();

        if (ta.hasAttribute('data-pt-panel')) {
            var resizer = document.createElement('div');
            resizer.className = 'pt-editor-resizer';
            resizer.title = 'Drag to resize';
            var panel = buildPanel(ta);
            row.appendChild(resizer);
            row.appendChild(panel);
            wireResizer(row, resizer, panel);
            syncPanelHeight(editor, panel);
            wirePanelToggle(editor, resizer, panel);
        }
        ta.dispatchEvent(new CustomEvent('pt-editor-ready', { detail: { editor: api } }));
    }

    // TeeBox addition (not from the playground): the reference panel is hidden by default — most
    // edits don't need it — and toggled by a small ƒ button pinned to the editor's top-right
    // corner. The resizer hides with the panel. The choice persists per browser via localStorage
    // (same pattern as the pages' auto-refresh toggle).
    function wirePanelToggle(editor, resizer, panel) {
        var KEY = 'teebox-fn-panel';
        var btn = document.createElement('button');
        btn.type = 'button';
        btn.className = 'pt-fn-toggle';
        btn.textContent = 'ƒ';
        btn.title = 'Built-in function reference';
        editor.appendChild(btn);
        var open = false;
        try { open = window.localStorage.getItem(KEY) === '1'; } catch (e) { }
        function apply() {
            resizer.style.display = open ? '' : 'none';
            panel.style.display = open ? '' : 'none';
            btn.classList.toggle('active', open);
        }
        btn.addEventListener('click', function () {
            open = !open;
            try {
                if (open) { window.localStorage.setItem(KEY, '1'); } else { window.localStorage.removeItem(KEY); }
            } catch (e) { }
            apply();
        });
        apply();
    }

    // The panel stands exactly as tall as the code editor. The editor height is driven by the textarea
    // (its `rows` + user resize), so observe it and mirror the height onto the panel; the panel's list
    // scrolls internally. Falls back to a one-time sync where ResizeObserver is unavailable.
    function syncPanelHeight(editor, panel) {
        function apply() { panel.style.height = editor.offsetHeight + 'px'; }
        apply();
        if (typeof ResizeObserver === 'function') {
            new ResizeObserver(apply).observe(editor);
        }
    }

    // Drag the handle to trade width between the editor (flex:1) and the panel. Ported from the
    // playground's fn-resizer; scoped to this row so multiple editors on a page don't interfere.
    function wireResizer(row, resizer, panel) {
        var MIN = 220, EDITOR_MIN = 320, dragging = false;
        function onMove(clientX) {
            var rect = row.getBoundingClientRect();
            var width = rect.right - clientX;
            var max = rect.width - EDITOR_MIN;
            if (width < MIN) width = MIN;
            if (width > max) width = Math.max(MIN, max);
            panel.style.width = width + 'px';
        }
        resizer.addEventListener('mousedown', function (e) {
            e.preventDefault();
            dragging = true;
            resizer.classList.add('dragging');
            document.body.style.cursor = 'col-resize';
            document.body.style.userSelect = 'none';
        });
        document.addEventListener('mousemove', function (e) { if (dragging) onMove(e.clientX); });
        document.addEventListener('mouseup', function () {
            if (!dragging) return;
            dragging = false;
            resizer.classList.remove('dragging');
            document.body.style.cursor = '';
            document.body.style.userSelect = '';
        });
    }

    function buildPanel(ta) {
        var panel = document.createElement('div'); panel.className = 'pt-fn-panel';
        var header = document.createElement('div'); header.className = 'pt-fn-header';
        header.innerHTML = '<span class="pt-fn-title">Built-in Functions</span>';
        var list = document.createElement('div'); list.className = 'pt-fn-list';
        var detail = document.createElement('div'); detail.className = 'pt-fn-detail';
        detail.innerHTML = '<div class="pt-fn-empty">Select a function to see its signature, a sample and its output.</div>';

        var html = '';
        BUILTIN_DOCS.forEach(function (g) {
            html += '<div class="pt-fn-cat">' + escapeHtml(g.cat) + '</div>';
            g.fns.forEach(function (f) {
                html += '<button type="button" class="pt-fn-item" data-fn="' + escapeHtml(f.name) + '">' + escapeHtml(f.name) + '</button>';
            });
        });
        list.innerHTML = html;

        list.addEventListener('click', function (e) {
            var btn = e.target.closest ? e.target.closest('.pt-fn-item') : null;
            if (!btn) return;
            var f = FN_INDEX[btn.getAttribute('data-fn')];
            if (!f) return;
            Array.prototype.forEach.call(list.querySelectorAll('.pt-fn-item'), function (b) {
                b.classList.toggle('active', b === btn);
            });
            var returnsHtml = f.returns ? '<div class="pt-fn-field-label">Returns</div><div class="pt-fn-field">' + escapeHtml(f.returns) + '</div>' : '';
            var failsHtml = f.fails ? '<div class="pt-fn-field-label">Fails</div><div class="pt-fn-field pt-fn-field-fail">' + escapeHtml(f.fails) + '</div>' : '';
            // The trailing newline keeps a final empty output line visible.
            var outputHtml = f.output === undefined ? '' :
                '<div class="pt-fn-field-label">Output' +
                (f.outputNote ? '<span class="pt-fn-output-note"> · ' + escapeHtml(OUTPUT_NOTES[f.outputNote]) + '</span>' : '') + '</div>' +
                '<pre class="pt-fn-sample pt-fn-output">' + escapeHtml(f.output) + '\n</pre>';
            var insertHtml = ta.readOnly ? '' :
                '<button type="button" class="pt-fn-insert">Insert ' + escapeHtml(f.name) + '()</button>';
            detail.innerHTML =
                '<div class="pt-fn-sig">' + escapeHtml(f.sig) + '</div>' +
                '<div class="pt-fn-desc">' + escapeHtml(f.desc) + '</div>' +
                returnsHtml + failsHtml +
                '<div class="pt-fn-field-label">Sample</div><pre class="pt-fn-sample">' + escapeHtml(f.sample) + '</pre>' +
                outputHtml + insertHtml;
            var insert = detail.querySelector('.pt-fn-insert');
            if (insert) {
                insert.addEventListener('click', function () {
                    insertAtCursor(ta, f.name + '()');
                });
            }
        });

        panel.appendChild(header);
        panel.appendChild(list);
        panel.appendChild(detail);
        return panel;
    }

    function init() {
        var editors = document.querySelectorAll('textarea[data-pt-editor]');
        Array.prototype.forEach.call(editors, upgrade);
    }
    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', init);
    } else {
        init();
    }
})();
