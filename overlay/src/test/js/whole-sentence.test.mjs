import assert from 'node:assert/strict';
import { beforeEach, test } from 'node:test';
import { popupPage } from '../../../../scripts/page-tests/harness.mjs';

const labels = {
    wholeSentence: 'Whole sentence',
    wholeSentenceListen: 'Listen',
    wholeSentenceStop: 'Stop',
    wholeSentenceShare: 'Share',
    copySentence: 'Copy sentence',
    wholeSentence_idiom: 'Idiom',
    wholeSentence_proverb: 'Proverb',
    wholeSentenceOpen: 'Open entry',
    wholeSentenceOr: 'Or:',
    wholeSentenceUnknown: 'Not in the dictionaries',
    wholeSentenceByLength: 'Longest words',
    wholeSentenceTranslation: 'Automatic translation',
    wholeSentenceCopyTranslation: 'Copy the translation',
    translating: 'Translating…',
};

// As the app sends them: what has its default value is missing.
const word = (text, reading, meaning, extra = {}) => ({ text, expression: text, reading, meaning, ...extra });
const one = (...words) => ({ divisions: [words] });

let page;
let Popup;
let content;
let button;

const wordState = (extra = {}) => ({
    theme: 'light',
    source: { text: '生命', matched: 2, lang: 'zh-Hans' },
    results: [{ lang: 'zh-Hans', term: { expression: '生命', reading: 'shēngmìng', glossaries: [] } }],
    sentence: '我在研究生命。',
    hasWholeSentence: true,
    labels,
    ...extra,
});
const sentenceState = (text, extra = {}) => ({
    theme: 'light',
    source: { text: 'Whole sentence', matched: 0, lang: 'zh-Hans' },
    wholeSentence: { request: 1, text, ...extra },
    labels,
});
/** Opens the view of [text] over a word and fills it. */
function open(text, sections, extra = {}) {
    Popup.render(wordState());
    Popup.push(sentenceState(text));
    Popup.showWholeSentence(1, { sections, done: true, ...extra });
}

const find = selector => content.querySelector(selector);
const texts = selector => [...content.querySelectorAll(selector)].map(node => node.textContent);
/** The text over each group of characters, as "字:reading"; text without a reading as it is. */
const ruby = () => [...find('.sentence-text').childNodes].flatMap(node => node.className === 'sentence-word' ? [...node.childNodes] : [node])
    .map(node => {
        if (node.nodeName !== 'RUBY') return node.textContent;
        const reading = node.querySelector('rt').textContent;
        return `${node.textContent.slice(0, -reading.length)}:${reading}`;
    });
/** The rows as "word reading meaning", those of an expression's words after two spaces. */
const rows = () => [...content.querySelectorAll('.sentence-row')].filter(row => !row.closest('[hidden]'))
    .map(row => (row.closest('.sentence-expression-words') ? '  ' : '') + [...row.children].map(part => part.textContent).join(' '));
const calls = name => page.calls.filter(call => call[0] === name);

const life = one(
    word('我', 'wǒ', 'I; me'), word('在', 'zài', 'to be at'), word('研究', 'yánjiū', 'to study'), word('生命', 'shēngmìng', 'life'),
    { text: '。' },
);

beforeEach(() => {
    page = popupPage();
    Popup = page.global('Popup');
    content = page.document.getElementById('content');
    button = page.document.getElementById('whole-sentence');
    Popup.setAppearance({ lang: 'zh-Hans' });
});

test('the button is there only for a sentence the app can read', () => {
    Popup.render(wordState());
    assert.equal(button.hidden, false);
    assert.equal(button.getAttribute('aria-label'), 'Whole sentence');
    button.click();
    assert.deepEqual(calls('onWholeSentence'), [['onWholeSentence']]);
    Popup.render(wordState({ hasWholeSentence: false }));
    assert.equal(button.hidden, true);
    Popup.render(wordState({ hasWholeSentence: undefined, results: [], message: 'Nothing' }));
    assert.equal(button.hidden, true);
});

test('a sentence can be read where its word was not found', () => {
    Popup.render(wordState({ results: [], message: 'Nothing' }));
    assert.equal(button.hidden, false);
});

test('the button waits for the final text', () => {
    Popup.render(wordState({ noteWait: true }));
    assert.equal(button.getAttribute('aria-disabled'), 'true');
    button.click();
    assert.deepEqual(calls('onWholeSentence'), []);
    assert.equal(calls('onNoteWaiting').length, 1);
    Popup.update(wordState());
    assert.equal(button.getAttribute('aria-disabled'), 'false');
    button.click();
    assert.equal(calls('onWholeSentence').length, 1);
});

test('without the header the button is among those of the first entry', () => {
    Popup.render(wordState({ hideSource: true }));
    assert.equal(button.hidden, true);
    const inline = content.querySelectorAll('.entry-actions > .action-whole-sentence');
    assert.equal(inline.length, 1);
    inline[0].click();
    assert.equal(calls('onWholeSentence').length, 1);
    Popup.update(wordState({ hideSource: true, noteWait: true }));
    assert.equal(find('.action-whole-sentence').getAttribute('aria-disabled'), 'true');
    Popup.update(wordState({ hideSource: true, hasWholeSentence: false }));
    assert.equal(find('.action-whole-sentence'), null);
});

test('the sentence has a reading over each character and its words below', () => {
    open('我在研究生命。', [life]);
    assert.deepEqual(ruby(), ['我:wǒ', '在:zài', '研:yán', '究:jiū', '生:shēng', '命:mìng', '。']);
    assert.deepEqual([...find('.sentence-text').querySelectorAll('.syllable')].map(node => node.dataset.tone), ['3', '4', '2', '1', '1', '4']);
    assert.deepEqual(rows(), ['我 wǒ I; me', '在 zài to be at', '研究 yánjiū to study', '生命 shēngmìng life']);
    assert.deepEqual([...find('.sentence-row .syllable').parentNode.querySelectorAll('.syllable')].map(node => node.dataset.tone), ['3']);
    assert.equal(button.hidden, true);
    assert.equal(find('.sentence-loading'), null);
});

test('the text shows at once and its words as they are read', () => {
    const text = '我在研究生命。明天见。';
    Popup.render(wordState());
    Popup.push(sentenceState(text));
    assert.equal(find('.sentence-text').textContent, text);
    assert.notEqual(find('.sentence-loading'), null);
    Popup.showWholeSentence(1, { sections: [life] });
    assert.deepEqual(ruby().slice(-2), ['。', '明天见。']);
    assert.notEqual(find('.sentence-loading'), null);
    assert.equal(rows().length, 4);
    Popup.showWholeSentence(1, { sections: [life, one(word('明天', 'míngtiān', 'tomorrow'), word('见', 'jiàn', 'to see'), { text: '。' })], done: true });
    assert.equal(find('.sentence-loading'), null);
    assert.equal(rows().length, 6);
});

test('an answer for a view that is gone changes nothing', () => {
    Popup.render(wordState());
    Popup.push(sentenceState('我在研究生命。'));
    page.document.getElementById('back').click();
    Popup.showWholeSentence(1, { sections: [life], done: true });
    assert.equal(find('.sentence-text'), null);
    assert.equal(find('.expression').textContent.startsWith('生'), true);
    // Another sentence was opened meanwhile.
    Popup.push({ ...sentenceState('明天见。'), wholeSentence: { request: 2, text: '明天见。' } });
    Popup.showWholeSentence(1, { sections: [life], done: true });
    assert.equal(find('.sentence-text').textContent, '明天见。');
    // Another word was pointed at.
    Popup.render(wordState({ source: { text: '天', matched: 1 }, results: [] }));
    Popup.showWholeSentence(2, { sections: [life], done: true });
    assert.equal(find('.sentence-text'), null);
});

test('a row opens the entry with its reading, and the way back leads to the sentence as it was', () => {
    open('我在研究生命。', [life]);
    content.querySelectorAll('.sentence-row')[2].click();
    assert.deepEqual(calls('onLookup'), [['onLookup', '研究', 'yánjiū']]);
    Popup.push(wordState({ source: { text: '研究', matched: 2 }, hasWholeSentence: false }));
    assert.equal(find('.sentence-text'), null);
    assert.equal(button.hidden, true);
    page.document.getElementById('back').click();
    assert.equal(rows().length, 4);
    assert.equal(calls('onWholeSentenceClosed').length, 0);
    page.document.getElementById('back').click();
    assert.equal(calls('onWholeSentenceClosed').length, 1);
    assert.equal(find('.sentence-text'), null);
    assert.equal(button.hidden, false);
});

test('an answer that comes while an entry is open is there on the way back', () => {
    Popup.render(wordState());
    Popup.push(sentenceState('我在研究生命。'));
    Popup.showWholeSentence(1, { sections: [life] });
    Popup.push(wordState({ hasWholeSentence: false }));
    Popup.showWholeSentence(1, { sections: [life], done: true });
    assert.equal(find('.sentence-text'), null);
    page.document.getElementById('back').click();
    assert.equal(find('.sentence-loading'), null);
    assert.equal(rows().length, 4);
});

const snake = word('画蛇添足', 'huàshétiānzú', 'to ruin the effect by adding sth superfluous', {
    label: 'idiom',
    words: [word('画', 'huà', 'to draw'), word('蛇', 'shé', 'snake'), word('添', 'tiān', 'to add'), word('足', 'zú', 'foot')],
});

test('an expression is one block with its label, and a tap shows its words', () => {
    open('别画蛇添足。', [one(word('别', 'bié', "don't"), snake, { text: '。' })]);
    assert.deepEqual(rows(), ["别 bié don't", '画蛇添足 huàshétiānzú Idiom to ruin the effect by adding sth superfluous']);
    const row = content.querySelectorAll('.sentence-row')[1];
    assert.equal(row.getAttribute('aria-expanded'), 'false');
    row.click();
    assert.equal(row.getAttribute('aria-expanded'), 'true');
    assert.deepEqual(rows().slice(2), ['  画 huà to draw', '  蛇 shé snake', '  添 tiān to add', '  足 zú foot']);
    assert.deepEqual(calls('onLookup'), []);
    find('.sentence-open').click();
    assert.deepEqual(calls('onLookup'), [['onLookup', '画蛇添足', 'huàshétiānzú']]);
    // Drawn again, it is still open.
    Popup.push(wordState());
    page.document.getElementById('back').click();
    assert.equal(rows().length, 6);
    content.querySelectorAll('.sentence-row')[1].click();
    assert.equal(rows().length, 2);
});

test('a block the dictionary does not mark has no label and opens its entry', () => {
    open('他吃醋了', [one(word('他', 'tā', 'he'), word('吃醋', 'chīcù', 'to feel jealous'), word('了', 'le', 'completed action'))]);
    assert.equal(find('.sentence-label'), null);
    content.querySelectorAll('.sentence-row')[1].click();
    assert.deepEqual(calls('onLookup'), [['onLookup', '吃醋', 'chīcù']]);
});

test('another likely division takes the place of the first, and back', () => {
    const horse = { divisions: [
        [word('马上', 'mǎshàng', 'at once')],
        [word('马', 'mǎ', 'horse'), word('上', 'shàng', 'on')],
    ] };
    open('他在马上', [one(word('他', 'tā', 'he'), word('在', 'zài', 'at')), horse]);
    assert.deepEqual(rows().slice(2), ['马上 mǎshàng at once']);
    assert.deepEqual(texts('.sentence-division'), ['马 · 上']);
    assert.equal(find('.sentence-divisions').textContent.startsWith('Or:'), true);
    find('.sentence-division').click();
    assert.deepEqual(rows().slice(2), ['马 mǎ horse', '上 shàng on']);
    assert.deepEqual(ruby().slice(2), ['马:mǎ', '上:shàng']);
    assert.deepEqual(texts('.sentence-division'), ['马上']);
    find('.sentence-division').click();
    assert.deepEqual(rows().slice(2), ['马上 mǎshàng at once']);
});

test('punctuation, numbers and Latin text stay without a reading or a row', () => {
    open('我有3件 T恤，OK？', [one(
        word('我', 'wǒ', 'I'), word('有', 'yǒu', 'to have'), { text: '3' }, word('件', 'jiàn', 'item'), { text: ' ' },
        word('T恤', 'Txù', 'T-shirt'), { text: '，OK？' },
    )]);
    assert.deepEqual(ruby(), ['我:wǒ', '有:yǒu', '3', '件:jiàn', ' ', 'T', '恤:xù', '，OK？']);
    assert.deepEqual(rows(), ['我 wǒ I', '有 yǒu to have', '件 jiàn item', 'T恤 Txù T-shirt']);
});

test('an expression written with a comma has its readings over its characters', () => {
    const cao = extra => word('说曹操，曹操到', 'shuōCáoCāo,CáoCāodào', 'speak of the devil', extra);
    const readings = ['说:shuō', '曹:Cáo', '操:Cāo', '曹:Cáo', '操:Cāo', '到:dào'];
    open('说曹操曹操到', [one(cao({ text: '说曹操曹操到' }))]);
    assert.deepEqual(ruby(), readings);
    open('说曹操，曹操到', [one(cao())]);
    assert.deepEqual(ruby(), [...readings.slice(0, 3), '，', ...readings.slice(3)]);
    find('.sentence-row').click();
    assert.deepEqual(calls('onLookup'), [['onLookup', '说曹操，曹操到', 'shuōCáoCāo,CáoCāodào']]);
});

test('a reading that does not match the characters is over the whole word', () => {
    open('一会儿见', [one(word('一会儿', 'yīhuìr', 'a while'), word('见', 'jiàn', 'to see'))]);
    assert.deepEqual(ruby(), ['一:yī', '会:huì', '儿:r', '见:jiàn']);
    open('AA制吧', [one(word('AA制', 'AA', 'to go Dutch'), word('吧', 'ba', 'particle'))]);
    assert.deepEqual(ruby(), ['AA制:AA', '吧:ba']);
});

test('an unknown word is shown as such', () => {
    open('我在囧囧', [one(word('我', 'wǒ', 'I'), word('在', 'zài', 'at'), { text: '囧囧', unknown: true })]);
    assert.deepEqual(ruby(), ['我:wǒ', '在:zài', '囧囧']);
    assert.deepEqual(rows(), ['我 wǒ I', '在 zài at', '囧囧 Not in the dictionaries']);
    const unknown = content.querySelectorAll('.sentence-row')[2];
    unknown.click();
    assert.deepEqual(calls('onLookup'), []);
});

test('a second tap on the listen button stops, and so does the end of the sentence', () => {
    open('我在研究生命。', [life]);
    const listen = () => find('.action-listen');
    listen().click();
    assert.deepEqual(calls('onListenSentence'), [['onListenSentence', 1, '我在研究生命。']]);
    assert.equal(listen().getAttribute('aria-label'), 'Listen');
    Popup.setSentenceListening(1, true);
    assert.equal(listen().getAttribute('aria-label'), 'Stop');
    assert.equal(listen().getAttribute('aria-pressed'), 'true');
    listen().click();
    assert.equal(calls('onListenSentence').length, 2);
    Popup.setSentenceListening(1, false);
    assert.equal(listen().getAttribute('aria-pressed'), 'false');
    // Of another view.
    Popup.setSentenceListening(7, true);
    assert.equal(listen().getAttribute('aria-pressed'), 'false');
});

test('the sentence is copied and shared as it was read', () => {
    open('我在研究生命。', [life]);
    find('.action-copy').click();
    assert.deepEqual(calls('onCopy'), [['onCopy', '我在研究生命。']]);
    find('.action-share').click();
    assert.deepEqual(calls('onShareSentence'), [['onShareSentence', '我在研究生命。']]);
});

test('without dictionaries the sentence stays with a message', () => {
    open('我在研究生命。', [], { message: 'No dictionaries' });
    assert.equal(find('.sentence-text').textContent, '我在研究生命。');
    assert.equal(find('.message').textContent, 'No dictionaries');
    assert.equal(find('.sentence-loading'), null);
    assert.notEqual(find('.action-listen'), null);
});

test('it says when words are divided by length alone', () => {
    open('我在研究生命。', [life], { byLength: true });
    assert.equal(find('.sentence-hint').textContent, 'Longest words');
    open('我在研究生命。', [life]);
    assert.equal(find('.sentence-hint'), null);
});

test('the view can be the first one, without a word under it', () => {
    Popup.setTranslation({ enabled: true });
    Popup.render(sentenceState('我在研究生命。'));
    Popup.showWholeSentence(1, { sections: [life], done: true });
    assert.equal(rows().length, 4);
    assert.equal(page.document.getElementById('back').hidden, true);
    assert.equal(page.document.getElementById('translate').hidden, true);
    assert.equal(page.document.getElementById('copy-sentence').hidden, true);
    assert.equal(button.hidden, true);
});

test('a refined scan of the same word keeps the sentence open', () => {
    open('我在研究生命。', [life]);
    Popup.render(wordState({ engine: 'Lens' }), { continued: true, refined: true });
    assert.equal(rows().length, 4);
    Popup.update(wordState({ theme: 'dark' }));
    assert.equal(rows().length, 4);
    assert.equal(page.document.documentElement.dataset.theme, 'dark');
});

const translation = () => find('.sentence-translation');

test('without a translator the view has no translation block', () => {
    open('我在研究生命。', [life]);
    assert.equal(translation().hidden, true);
    assert.equal(translation().textContent, '');
    assert.equal(rows().length, 4);
});

test('the translation is between the sentence and its words and says that it is automatic', () => {
    open('我在研究生命。', [life]);
    Popup.showSentenceTranslation(1, { loading: true });
    assert.equal(translation().hidden, false);
    assert.equal(translation().textContent, 'Automatic translationTranslating…');
    Popup.showSentenceTranslation(1, { text: 'Studio la vita.', service: 'Offline Translator', lang: 'it' });
    assert.equal(find('.sentence-translation .chip').textContent, 'Automatic translation');
    assert.equal(find('.sentence-translation-text').textContent, 'Studio la vita.');
    assert.equal(find('.sentence-translation-text').lang, 'it');
    const order = [...find('.whole-sentence').children].map(node => node.className);
    assert.deepEqual(order.slice(0, 4), ['sentence-text', 'sentence-tools', 'sentence-translation', 'sentence-row']);
});

test('the words do not wait for the translation, nor the translation for the words', () => {
    Popup.render(wordState());
    Popup.push(sentenceState('我在研究生命。'));
    Popup.showSentenceTranslation(1, { loading: true });
    Popup.showWholeSentence(1, { sections: [life], done: true });
    assert.equal(rows().length, 4);
    assert.match(translation().textContent, /Translating…/);

    Popup.push({ ...sentenceState('明天见。'), wholeSentence: { request: 2, text: '明天见。' } });
    Popup.showSentenceTranslation(2, { text: 'A domani.' });
    assert.equal(find('.sentence-translation-text').textContent, 'A domani.');
    assert.notEqual(find('.sentence-loading'), null);
    Popup.showWholeSentence(2, { sections: [one(word('明天', 'míngtiān', 'tomorrow'), word('见', 'jiàn', 'to see'), { text: '。' })], done: true });
    assert.equal(find('.sentence-translation-text').textContent, 'A domani.');
});

test('a translation that comes late leaves the words as they are', () => {
    open('别画蛇添足。', [one(word('别', 'bié', "don't"), snake, { text: '。' })]);
    const row = content.querySelectorAll('.sentence-row')[1];
    row.click();
    Popup.showSentenceTranslation(1, { text: 'Non esagerare.' });
    assert.equal(content.querySelectorAll('.sentence-row')[1], row);
    assert.equal(rows().length, 6);
    // The dictionary still explains the expression.
    assert.equal(rows()[1], '画蛇添足 huàshétiānzú Idiom to ruin the effect by adding sth superfluous');
});

test('the translation is copied alone', () => {
    open('我在研究生命。', [life]);
    Popup.showSentenceTranslation(1, { text: 'Studio la vita.', sentence: '我在研究生命。' });
    const copy = find('.sentence-translation .action-copy-translation');
    assert.equal(copy.getAttribute('aria-label'), 'Copy the translation');
    copy.click();
    assert.deepEqual(calls('onCopy'), [['onCopy', 'Studio la vita.']]);
});

test('a failed translation says why and has nothing to copy', () => {
    open('我在研究生命。', [life]);
    Popup.showSentenceTranslation(1, { error: 'Chinese is missing.' });
    assert.equal(find('.sentence-translation .translation-error').textContent, 'Chinese is missing.');
    assert.equal(find('.sentence-translation .action-copy-translation'), null);
    assert.equal(rows().length, 4);
});

test('a translation is text, never markup', () => {
    open('我在研究生命。', [life]);
    Popup.showSentenceTranslation(1, { text: '<b>a</b> & "b" < c' });
    assert.equal(find('.sentence-translation-text').textContent, '<b>a</b> & "b" < c');
    assert.equal(find('.sentence-translation-text').children.length, 0);
});

test('a translation goes only to the view it is for', () => {
    Popup.render(wordState());
    Popup.push(sentenceState('我在研究生命。'));
    Popup.showSentenceTranslation(1, { loading: true });
    // An entry covers the sentence: the translation is there on the way back.
    Popup.push(wordState({ hasWholeSentence: false }));
    Popup.showSentenceTranslation(1, { text: 'Studio la vita.' });
    assert.equal(translation(), null);
    page.document.getElementById('back').click();
    assert.equal(find('.sentence-translation-text').textContent, 'Studio la vita.');
    // The view of the first sentence is gone.
    page.document.getElementById('back').click();
    Popup.push({ ...sentenceState('明天见。'), wholeSentence: { request: 2, text: '明天见。' } });
    Popup.showSentenceTranslation(1, { text: 'Studio la vita.' });
    assert.equal(translation().hidden, true);
});
