const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');
const vm = require('node:vm');

const html = fs.readFileSync(path.join(__dirname, '..', '..', 'app', 'src', 'main', 'assets', 'index.html'), 'utf8');
const script = html.match(/<script>([\s\S]*)<\/script>/);
if (!script) throw new Error('Shared app script was not found.');

const context = vm.createContext({
  window: { addEventListener() {} },
  document: { addEventListener() {}, hidden: false },
  navigator: { onLine: true },
  setInterval() {}
});
vm.runInContext(script[1].replace(/\ninit\(\);\s*$/, ''), context);

function plain(value) {
  return JSON.parse(JSON.stringify(value));
}

function note(id, updated, body) {
  return { id, title: id, body, categoryId: '', favorite: false, created: updated, updated };
}

test('sync keeps the newest note revision and applies deletion tombstones', () => {
  const merged = plain(context.mergeCloudData(
    {
      notes: [note('edited', 200, 'local'), note('deleted', 150, 'stale')],
      categories: [],
      settings: { theme: 'roxo' },
      deletedNotes: [{ id: 'deleted', deleted: 151 }],
      deletedCategories: []
    },
    {
      notes: [note('edited', 100, 'old'), note('deleted', 150, 'stale'), note('remote', 300, 'new')],
      categories: [],
      settings: { theme: 'oceano' },
      deletedNotes: [],
      deletedCategories: []
    }
  ));

  assert.deepEqual(merged.notes.map(item => [item.id, item.body]).sort(), [
    ['edited', 'local'],
    ['remote', 'new']
  ]);
  assert.deepEqual(merged.deletedNotes, [{ id: 'deleted', deleted: 151 }]);
});

test('sync removes deleted categories and clears surviving note references', () => {
  const merged = plain(context.mergeCloudData(
    {
      notes: [],
      categories: [],
      settings: { theme: 'roxo' },
      deletedNotes: [],
      deletedCategories: [{ id: 'old-category', deleted: 300 }]
    },
    {
      notes: [note('survivor', 350, 'kept')],
      categories: [{ id: 'old-category', name: 'Casa', color: '#a855f7', updated: 250 }],
      settings: { theme: 'oceano' },
      deletedNotes: [],
      deletedCategories: []
    }
  ));

  assert.deepEqual(merged.categories, []);
  assert.equal(merged.notes[0].categoryId, '');
});

test('sync unifies same-name starter categories across devices', () => {
  const merged = plain(context.mergeCloudData(
    {
      notes: [{ ...note('local-note', 100, 'local'), categoryId: 'local-cat' }],
      categories: [{ id: 'local-cat', name: 'Pessoal', color: '#a855f7', updated: 10 }],
      settings: { theme: 'roxo' },
      deletedNotes: [],
      deletedCategories: []
    },
    {
      notes: [{ ...note('remote-note', 200, 'remote'), categoryId: 'remote-cat' }],
      categories: [{ id: 'remote-cat', name: 'pessoal', color: '#3b82f6', updated: 20 }],
      settings: { theme: 'oceano' },
      deletedNotes: [],
      deletedCategories: []
    }
  ));

  assert.equal(merged.categories.length, 1);
  assert.equal(merged.categories[0].id, 'remote-cat');
  assert.deepEqual(merged.notes.map(item => item.categoryId), ['remote-cat', 'remote-cat']);
});

test('sync keeps local category changes made while the cloud request is in flight', async () => {
  let releaseGist;
  let requestStarted;
  let savedData;
  const gistResponse = new Promise(resolve => { releaseGist = resolve; });
  const started = new Promise(resolve => { requestStarted = resolve; });
  const elements = new Map();
  const element = id => {
    if (!elements.has(id)) {
      elements.set(id, {
        value: '',
        classList: { add() {}, remove() {}, toggle() {} },
        focus() {}
      });
    }
    return elements.get(id);
  };
  const emptyCloud = JSON.stringify({
    notes: [],
    categories: [],
    settings: { theme: 'roxo' },
    deletedNotes: [],
    deletedCategories: []
  });
  const syncContext = vm.createContext({
    window: { addEventListener() {} },
    document: {
      addEventListener() {},
      getElementById: element,
      documentElement: { style: { setProperty() {} } },
      hidden: false
    },
    navigator: { onLine: true },
    setInterval() {},
    setTimeout() {},
    clearTimeout() {},
    Vault: {
      getCloudConfig: () => JSON.stringify({ token: 'token', password: '0123456789', gist: 'gist-id' }),
      saveCloudConfig() {},
      encryptCloud: value => value,
      decryptCloud: value => value,
      saveData: value => { savedData = value; }
    },
    fetch: async () => {
      requestStarted();
      await gistResponse;
      return {
        ok: true,
        status: 200,
        json: async () => ({
          files: { 'notas-uteis.enc.json': { size: emptyCloud.length, content: emptyCloud } }
        })
      };
    }
  });
  vm.runInContext(script[1].replace(/\ninit\(\);\s*$/, ''), syncContext);

  const syncing = vm.runInContext('syncCloud(false)', syncContext);
  await started;
  vm.runInContext(`
    categories.push({ id: 'new-category', name: 'Trabalho', color: '#a855f7', updated: 200 });
    notes.push({
      id: 'new-note', title: 'Rascunho', body: 'Conteúdo',
      categoryId: 'new-category', favorite: false, created: 200, updated: 200
    });
  `, syncContext);
  releaseGist();

  assert.equal(await syncing, true);
  const saved = JSON.parse(savedData);
  assert.equal(saved.categories.some(item => item.id === 'new-category'), true);
  assert.equal(saved.notes.find(item => item.id === 'new-note').categoryId, 'new-category');
});
