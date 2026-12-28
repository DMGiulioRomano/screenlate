import assert from 'node:assert/strict';
import { beforeEach, test } from 'node:test';
import { popupPage } from '../../../../scripts/page-tests/harness.mjs';

const labels = {
    composition: 'Composition',
    compositionRadical: 'Radical',
    compositionParts: 'Parts',
    compositionPartsMissing: 'Some parts are missing',
    compositionMeaning: 'Meaning',
    compositionSound: 'Sound',
    compositionType: 'Type',
    compositionType_pictographic: 'Drawing',
    compositionType_ideographic: 'Idea',
    compositionType_meaning_sound: 'Meaning + sound',
    compositionHint: 'Explanation',
};

// As the app sends them: missing data is null, empty or false.
const character = (character, pinyin = '', definition = '', count = 1) => ({ character, pinyin, definition, count });
const composition = (own, extra = {}) => ({
    character: own, radical: null, parts: [], partsMissing: false, type: null, meaning: null, sound: null, hint: '', ...extra,
});

const woman = character('女', 'nǚ', 'woman, girl; female');
const horse = character('马', 'mǎ', 'horse');
const mother = composition(character('妈', 'mā', 'mother, mama'), {
    radical: woman, parts: [woman, horse], type: 'meaning_sound', meaning: woman, sound: horse, hint: 'woman',
});

let page;
let Popup;
let content;

const state = (composition, entries = []) => ({
    theme: 'light',
    source: { text: composition.character.character, matched: 1, lang: 'zh-Hans' },
    kanji: { character: composition.character.character, lang: 'zh-Hans', entries, composition },
    labels,
});
const show = (...arguments_) => Popup.render(state(...arguments_));
const card = () => content.querySelector('.composition');
/** The rows of the card as { label: text }, with the lines of a row separated by " | ". */
const rows = () => Object.fromEntries([...card().querySelectorAll('.kanji-row')].map(row => [
    row.querySelector('.kanji-label').textContent,
    [...row.querySelectorAll('.composition-value')].map(line => [...line.children].map(part => part.textContent).join(' ') || line.textContent).join(' | '),
]));

beforeEach(() => {
    page = popupPage();
    Popup = page.global('Popup');
    content = page.document.getElementById('content');
    Popup.setAppearance({ lang: 'zh-Hans' });
});

test('a character of a meaning and a sound', () => {
    show(mother);
    assert.equal(card().querySelector('.dictionary-name').textContent, 'Composition');
    assert.deepEqual(rows(), {
        Radical: '女',
        Parts: '女 nǚ woman, girl; female Meaning: woman | 马 mǎ horse Sound: mǎ',
        Type: 'Meaning + sound',
    });
});

test('readings have the colour of their tone', () => {
    show(mother);
    const tones = [...card().querySelectorAll('.syllable')].map(syllable => [syllable.textContent, syllable.dataset.tone]);
    assert.deepEqual(tones, [['mā', '1'], ['nǚ', '3'], ['mǎ', '3'], ['mǎ', '3']]);
});

test('a character explained as a whole', () => {
    const tree = character('木', 'mù', 'tree', 3);
    show(composition(character('森', 'sēn', 'forest'), { radical: tree, parts: [tree], type: 'ideographic', hint: 'Many trees 木' }));
    assert.deepEqual(rows(), { Radical: '木', Parts: '木 ×3 mù tree', Type: 'Idea', Explanation: 'Many trees 木' });
});

test('a radical that is not among the parts has its reading and meaning', () => {
    show(composition(character('尧'), { radical: character('兀', 'wù', 'to cut off'), parts: [character('一', 'yī', 'one')] }));
    assert.equal(rows().Radical, '兀 wù to cut off');
});

test('a meaning or sound that is not a written part has its own row', () => {
    const father = character('父', 'fù', 'father');
    show(composition(character('爷', 'yé', 'grandfather'), {
        radical: father, parts: [father, character('卩', 'jié', 'seal')], type: 'meaning_sound',
        meaning: father, sound: character('耶', 'yé'), hint: 'father',
    }));
    assert.deepEqual(rows(), {
        Radical: '父', Parts: '父 fù father Meaning: father | 卩 jié seal', Type: 'Meaning + sound', Sound: '耶 yé',
    });
    show(composition(character('苏'), { type: 'meaning_sound', meaning: character('艸', 'cǎo', 'grass'), hint: 'plant' }));
    assert.deepEqual(rows(), { Type: 'Meaning + sound', Meaning: '艸 cǎo grass Meaning: plant' });
});

test('missing data is not shown', () => {
    show(composition(character('丨'), { radical: character('丨') }));
    assert.deepEqual(rows(), { Radical: '丨' });
    assert.equal(card().querySelector('.composition-own'), null);

    show(composition(character('产'), { parts: [character('立'), character('丿')], partsMissing: true, sound: character('立'), type: 'meaning_sound' }));
    assert.deepEqual(rows(), { Parts: '立 Sound | 丿 | Some parts are missing', Type: 'Meaning + sound' });
});

test('the reading and meaning of the character stand in for a missing dictionary', () => {
    show(mother);
    assert.equal(card().querySelector('.composition-own').textContent, 'mā mother, mama');
    show(mother, [{ dictionary: 'Hanzi', onyomi: 'mā', definitions: ['mother'] }]);
    assert.equal(card().querySelector('.composition-own'), null);
    const sections = [...content.querySelectorAll('.dictionary')].map(section => section.querySelector('.dictionary-name').textContent);
    assert.deepEqual(sections, ['Composition', 'Hanzi']);
});

test('a part opens its own card and back returns to the character', () => {
    show(mother);
    const buttons = [...card().querySelectorAll('button.composition-character')];
    assert.deepEqual(buttons.map(button => button.textContent), ['女', '女', '马']);
    buttons[2].click();
    assert.deepEqual(page.calls.filter(([name]) => name === 'onKanji'), [['onKanji', '马']]);

    Popup.push(state(composition(horse, { radical: horse, type: 'pictographic', hint: 'A horse' })));
    assert.deepEqual(rows(), { Radical: '马', Type: 'Drawing', Explanation: 'A horse' });
    // It is its own radical, which has no other card to open.
    assert.equal(card().querySelector('button.composition-character'), null);

    page.document.getElementById('back').click();
    assert.equal(content.querySelector('.kanji-character').textContent, '妈');
    assert.equal(rows().Type, 'Meaning + sound');
});

test('characters without a composition look as before', () => {
    Popup.render({
        theme: 'light',
        source: { text: '猫', matched: 1, lang: 'ja' },
        kanji: { character: '猫', lang: null, entries: [{ dictionary: 'KANJIDIC', onyomi: 'ビョウ', definitions: ['cat'] }], composition: null },
        labels: {},
    });
    assert.equal(card(), null);
    assert.equal(content.querySelectorAll('.dictionary').length, 1);
});

test('texts are shown as they are, not as markup', () => {
    show(composition(character('妈', '<b>a</b>', '<img src=x>'), { hint: '<i>x</i>', type: 'ideographic' }));
    assert.equal(card().querySelector('b, img, i'), null);
    assert.equal(rows().Explanation, '<i>x</i>');
});
