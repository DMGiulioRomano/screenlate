import assert from 'node:assert/strict';
import { beforeEach, test } from 'node:test';
import { popupPage } from '../../../../scripts/page-tests/harness.mjs';

const labels = {
    sites: 'Sites',
    siteDongChinese: 'Origin',
    siteMdbg: 'Dictionary',
    siteGrammar: 'Grammar',
    siteTatoeba: 'Sentences',
};

const result = (expression, extra = {}) => ({
    matched: expression,
    term: { expression, reading: '', glossaries: [{ dictionary: 'Dict', content: JSON.stringify(['meaning']) }] },
    lang: 'zh-Hans',
    ...extra,
});

let page;
let Popup;
let content;

const show = (...results) => Popup.render({
    theme: 'light', source: { text: results[0].term.expression, matched: 1, lang: 'zh-Hans' }, results, labels,
});
const button = () => content.querySelector('.action-sites');
const items = () => [...page.document.querySelectorAll('.menu .menu-item')];
const openedUrls = () => page.calls.filter(([name]) => name === 'onOpenUrl').map(([, url]) => url);
/** The addresses behind the menu's items, in order: each tap closes the menu, so it is opened anew. */
function urls() {
    button().click();
    const count = items().length;
    for (let i = 0; i < count; i++) {
        if (i > 0) button().click();
        items()[i].click();
    }
    return openedUrls();
}

beforeEach(() => {
    page = popupPage();
    Popup = page.global('Popup');
    content = page.document.getElementById('content');
    Popup.setAppearance({ lang: 'zh-Hans', sites: true });
});

test('a word opens its searches', () => {
    show(result('你好'));
    assert.deepEqual(urls(), [
        'https://www.dong-chinese.com/dictionary/search/%E4%BD%A0%E5%A5%BD',
        'https://www.mdbg.net/chinese/dictionary?page=worddict&wdrst=0&wdqb=%E4%BD%A0%E5%A5%BD',
        'https://resources.allsetlearning.com/chinese/grammar/index.php?search=%E4%BD%A0%E5%A5%BD',
        'https://tatoeba.org/it/sentences/search?from=cmn&to=ita&query=%E4%BD%A0%E5%A5%BD',
    ]);
});

test('a single character opens its page in the Dong Chinese wiki, outside the first plane too', () => {
    show(result('妈'));
    assert.equal(urls()[0], 'https://www.dong-chinese.com/wiki/%E5%A6%88');
    page.calls.length = 0;
    show(result('𠮟'));
    assert.equal(urls()[0], 'https://www.dong-chinese.com/wiki/%F0%A0%AE%9F');
});

test('a word cannot add anything to the address', () => {
    show(result('A&B=1/#?'));
    for (const url of urls()) assert.ok(url.endsWith('A%26B%3D1%2F%23%3F'), url);
});

test('the menu names the sites and says what each is for', () => {
    show(result('你好'));
    assert.equal(button().getAttribute('aria-label'), 'Sites');
    button().click();
    assert.deepEqual(items().map(item => [...item.children].map(line => line.textContent)), [
        ['Dong Chinese', 'Origin'],
        ['MDBG', 'Dictionary'],
        ['Chinese Grammar Wiki', 'Grammar'],
        ['Tatoeba', 'Sentences'],
    ]);
});

test('nothing is opened or loaded until a site is tapped', () => {
    show(result('你好'), result('你'));
    button().click();
    assert.deepEqual(openedUrls(), []);
    const loaded = [...page.document.querySelectorAll('[src], [href], [srcset]')].map(node => node.outerHTML);
    assert.deepEqual(loaded.filter(html => /https?:/.test(html)), []);
    assert.doesNotMatch(page.document.querySelector('.menu').innerHTML + button().outerHTML, /https?:|url\(/);
});

test('every Chinese entry has the button and an entry of another language has none', () => {
    show(result('你好'), result('妳好', { lang: 'zh-Hant' }), result('hello', { lang: undefined, fallbackLanguage: 'en' }));
    const entries = [...content.querySelectorAll('.entry')];
    assert.deepEqual(entries.map(entry => entry.querySelectorAll('.action-sites').length), [1, 1, 0]);

    Popup.setAppearance({ lang: 'ja', sites: false });
    show(result('猫', { lang: 'ja' }));
    assert.equal(button(), null);
});

test('the character view has the button', () => {
    Popup.render({
        theme: 'light',
        source: { text: '妈', matched: 1, lang: 'zh-Hans' },
        kanji: { character: '妈', lang: 'zh-Hans', entries: [{ dictionary: 'Hanzi', onyomi: 'mā', definitions: ['mother'] }] },
        labels,
    });
    assert.equal(urls()[0], 'https://www.dong-chinese.com/wiki/%E5%A6%88');
});

test('the setting hides the button and shows it again on an open page', () => {
    show(result('你好'));
    Popup.setAppearance({ lang: 'zh-Hans', sites: false });
    assert.equal(button(), null);
    Popup.setAppearance({ lang: 'zh-Hans', sites: true });
    assert.ok(button());
});
