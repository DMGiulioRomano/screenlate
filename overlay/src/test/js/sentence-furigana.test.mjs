// The exact {sentence-furigana} of notes, so that sharing its parts with other views cannot change what Anki gets.
import assert from 'node:assert/strict';
import { test } from 'node:test';
import { notePage } from '../../../../scripts/page-tests/harness.mjs';

const NoteData = notePage().global('NoteData');
const term = content => `<span class="term">${content}</span>`;
const ruby = (text, reading) => `<ruby>${text}<rt>${reading}</rt></ruby>`;
const colored = (color, text) => `<span style="color:${color}">${text}</span>`;

const chinese = [
    { text: '他', expression: '他', reading: 'tā' },
    { text: '在', expression: '在', reading: 'zài' },
    // The dictionary spells the word in the other script.
    { text: '銀行', expression: '银行', reading: 'yínháng' },
    { text: '，' },
    { text: '点儿', expression: '点儿', reading: 'diǎnr' },
    { text: ' 3 <b>' },
    { text: '吗', expression: '吗', reading: 'ma' },
    { text: '〇', expression: '〇', reading: '' },
];

test('chinese sentence furigana put each syllable over its character', () => {
    const { html, plain } = NoteData.sentenceFurigana(chinese, 'zh-Hans');
    assert.equal(html, [
        term(ruby('他', 'tā')), term(ruby('在', 'zài')), term(ruby('銀', 'yín') + ruby('行', 'háng')), term('，'),
        term(ruby('点', 'diǎn') + ruby('儿', 'r')), term(' 3 &lt;b&gt;'), term(ruby('吗', 'ma')), term('〇'),
    ].join(''));
    assert.equal(plain, '他[tā] 在[zài] 銀[yín] 行[háng]， 点[diǎn] 儿[r] 3 &lt;b&gt; 吗[ma]〇');
});

test('chinese sentence furigana with tone colors keep the plain text', () => {
    const { html, plain } = NoteData.sentenceFurigana(chinese, 'zh-Hans', true);
    assert.equal(html, [
        term(ruby('他', colored('#e53935', 'tā'))), term(ruby('在', colored('#3b82f6', 'zài'))),
        term(ruby('銀', colored('#ea7a1a', 'yín')) + ruby('行', colored('#ea7a1a', 'háng'))), term('，'),
        term(ruby('点', colored('#2e9e44', 'diǎn')) + ruby('儿', colored('#888888', 'r'))), term(' 3 &lt;b&gt;'),
        term(ruby('吗', colored('#888888', 'ma'))), term('〇'),
    ].join(''));
    assert.equal(plain, NoteData.sentenceFurigana(chinese, 'zh-Hans').plain);
});

test('a chinese reading that does not match the characters goes over the whole word', () => {
    const parts = [
        { text: 'T恤', expression: 'T恤', reading: 'T xù' },
        { text: '一石二鸟，一箭双雕', expression: '一石二鸟，一箭双雕', reading: 'yī shí èr niǎo , yī jiàn shuāng diāo' },
    ];
    const whole = NoteData.sentenceFurigana(parts, 'zh-Hans');
    assert.equal(whole.html, term(ruby('T恤', 'T xù')) + term(ruby('一石二鸟，一箭双雕', 'yī shí èr niǎo , yī jiàn shuāng diāo')));
    assert.equal(whole.plain, 'T恤[T xù] 一石二鸟，一箭双雕[yī shí èr niǎo , yī jiàn shuāng diāo]');
    // Only what splits into syllables takes tone colors.
    assert.equal(NoteData.sentenceFurigana(parts, 'zh-Hans', true).html, term(ruby('T恤', 'T xù')) + term(ruby('一石二鸟，一箭双雕', [
        colored('#e53935', 'yī'), ' ', colored('#ea7a1a', 'shí'), ' ', colored('#3b82f6', 'èr'), ' ', colored('#2e9e44', 'niǎo'), ' , ',
        colored('#e53935', 'yī'), ' ', colored('#3b82f6', 'jiàn'), ' ', colored('#e53935', 'shuāng'), ' ', colored('#e53935', 'diāo'),
    ].join(''))));
});

test('cantonese sentence furigana take jyutping, and other readings as they are written', () => {
    const parts = [
        { text: '我哋', expression: '我哋', reading: 'ngo5 dei6' },
        { text: '！' },
        { text: '巴士', expression: '巴士', reading: '!baa1 !si2' },
    ];
    const { html, plain } = NoteData.sentenceFurigana(parts, 'yue');
    assert.equal(html, term(ruby('我', 'ngo5') + ruby('哋', 'dei6')) + term('！') + term(ruby('巴士', '!baa1 !si2')));
    assert.equal(plain, '我[ngo5] 哋[dei6]！ 巴士[!baa1 !si2]');
    assert.equal(NoteData.sentenceFurigana(parts, 'yue', true).html,
        term(ruby('我', colored('#a855f7', 'ngo5')) + ruby('哋', colored('#00a3b4', 'dei6'))) + term('！') + term(ruby('巴士', '!baa1 !si2')));
});

test('arabic sentence furigana write the vowels into the word, colored or not', () => {
    const parts = [{ text: 'كتاب', expression: 'كتاب', reading: 'كِتَاب' }, { text: ' ' }];
    for (const tones of [false, true]) {
        const { html, plain } = NoteData.sentenceFurigana(parts, 'ar', tones);
        assert.equal(html, term('كِتَاب') + term(' '));
        assert.equal(plain, 'كِتَاب ');
    }
});

test('an empty sentence gives empty furigana', () => {
    // The object comes from the page's own realm.
    assert.deepEqual({ ...NoteData.sentenceFurigana([], 'zh-Hans') }, { html: '', plain: '' });
});
