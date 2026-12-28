const { app, BrowserWindow, dialog, ipcMain, safeStorage, shell } = require('electron');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');

const MAX_DATA_BYTES = 7 * 1024 * 1024;
const MAX_BACKUP_BYTES = 10 * 1024 * 1024;
const KDF_ITERATIONS = 250000;
const STORE_FILE = 'vault.json';
let mainWindow;

app.setName('Notas Úteis');

function requireEncryption() {
  if (!safeStorage.isEncryptionAvailable()) {
    throw new Error('A criptografia protegida do Windows não está disponível.');
  }
}

function storePath() {
  return path.join(app.getPath('userData'), STORE_FILE);
}

function readStore() {
  requireEncryption();
  const file = storePath();
  if (!fs.existsSync(file)) return { version: 1, failures: 0, blockedUntil: 0 };
  const value = JSON.parse(fs.readFileSync(file, 'utf8'));
  if (!value || value.version !== 1) throw new Error('O cofre local do Windows está inválido.');
  return value;
}

function writeStore(value) {
  const file = storePath();
  fs.mkdirSync(path.dirname(file), { recursive: true });
  const temporary = file + '.tmp';
  fs.writeFileSync(temporary, JSON.stringify(value), { mode: 0o600 });
  fs.renameSync(temporary, file);
}

function seal(value) {
  requireEncryption();
  return safeStorage.encryptString(value).toString('base64');
}

function unseal(value) {
  requireEncryption();
  if (!value) return '';
  return safeStorage.decryptString(Buffer.from(value, 'base64'));
}

function respond(event, action) {
  try {
    event.returnValue = action();
  } catch (error) {
    event.returnValue = { error: error.message || 'Falha ao acessar o cofre local.' };
  }
}

function derivePin(pin, salt) {
  return crypto.pbkdf2Sync(pin, salt, 180000, 32, 'sha256');
}

function normalizeConfig(text) {
  const config = JSON.parse(text);
  if (!config || typeof config !== 'object') throw new Error('Configuração de nuvem inválida.');
  const token = typeof config.token === 'string' ? config.token : '';
  const password = typeof config.password === 'string' ? config.password : '';
  const gist = typeof config.gist === 'string' ? config.gist : '';
  if (token.length > 500 || gist.length > 100 || (token && password.length < 10)) {
    throw new Error('Configuração de nuvem inválida.');
  }
  return { ...config, token, password, gist };
}

function encryptEnvelope(json, password) {
  if (!password || password.length < 10 || Buffer.byteLength(json, 'utf8') > MAX_DATA_BYTES) {
    throw new Error('Dados ou senha de sincronização inválidos.');
  }
  const salt = crypto.randomBytes(16);
  const iv = crypto.randomBytes(12);
  const key = crypto.pbkdf2Sync(password, salt, KDF_ITERATIONS, 32, 'sha256');
  const cipher = crypto.createCipheriv('aes-256-gcm', key, iv);
  const ciphertext = Buffer.concat([cipher.update(json, 'utf8'), cipher.final(), cipher.getAuthTag()]);
  key.fill(0);
  return JSON.stringify({
    app: 'notas-uteis',
    version: 1,
    iterations: KDF_ITERATIONS,
    kdf: 'pbkdf2-sha256',
    salt: salt.toString('base64'),
    iv: iv.toString('base64'),
    data: ciphertext.toString('base64')
  });
}

function decryptEnvelope(text, password) {
  if (!password || password.length < 10 || Buffer.byteLength(text, 'utf8') > MAX_BACKUP_BYTES) {
    throw new Error('Arquivo ou senha de sincronização inválidos.');
  }
  const envelope = JSON.parse(text);
  if (envelope.app !== 'notas-uteis' || envelope.version !== 1 || envelope.iterations !== KDF_ITERATIONS) {
    throw new Error('Este arquivo não é compatível com o Notas Úteis.');
  }
  const kdf = envelope.kdf === 'pbkdf2-sha256' ? 'sha256'
    : envelope.kdf === 'pbkdf2-sha1' ? 'sha1' : null;
  const salt = Buffer.from(envelope.salt, 'base64');
  const iv = Buffer.from(envelope.iv, 'base64');
  const encrypted = Buffer.from(envelope.data, 'base64');
  if (!kdf || salt.length !== 16 || iv.length !== 12 || encrypted.length < 16
      || encrypted.length > MAX_BACKUP_BYTES) {
    throw new Error('O arquivo criptografado é inválido.');
  }
  const key = crypto.pbkdf2Sync(password, salt, KDF_ITERATIONS, 32, kdf);
  const body = encrypted.subarray(0, encrypted.length - 16);
  const tag = encrypted.subarray(encrypted.length - 16);
  try {
    const decipher = crypto.createDecipheriv('aes-256-gcm', key, iv);
    decipher.setAuthTag(tag);
    return Buffer.concat([decipher.update(body), decipher.final()]).toString('utf8');
  } finally {
    key.fill(0);
  }
}

ipcMain.on('vault:hasPin', event => respond(event, () => !!readStore().pin));
ipcMain.on('vault:setPin', (event, pin) => respond(event, () => {
  if (typeof pin !== 'string' || !/^\d{4}$/.test(pin)) throw new Error('A senha deve ter exatamente 4 dígitos.');
  const state = readStore();
  const salt = crypto.randomBytes(16);
  state.pin = seal(JSON.stringify({
    salt: salt.toString('base64'),
    hash: derivePin(pin, salt).toString('base64')
  }));
  state.failures = 0;
  state.blockedUntil = 0;
  writeStore(state);
  return true;
}));
ipcMain.on('vault:verifyPin', (event, pin) => respond(event, () => {
  const state = readStore();
  const now = Date.now();
  if (now < (state.blockedUntil || 0)) return 'locked:' + Math.ceil((state.blockedUntil - now) / 1000);
  const saved = JSON.parse(unseal(state.pin));
  const expected = Buffer.from(saved.hash, 'base64');
  const actual = derivePin(typeof pin === 'string' ? pin : '', Buffer.from(saved.salt, 'base64'));
  const valid = expected.length === actual.length && crypto.timingSafeEqual(expected, actual);
  actual.fill(0);
  if (valid) {
    state.failures = 0;
    state.blockedUntil = 0;
    writeStore(state);
    return 'ok';
  }
  state.failures = (state.failures || 0) + 1;
  if (state.failures >= 5) {
    state.failures = 0;
    state.blockedUntil = now + 30000;
    writeStore(state);
    return 'locked:30';
  }
  writeStore(state);
  return 'invalid';
}));
ipcMain.on('vault:loadData', event => respond(event, () => {
  const state = readStore();
  return state.data ? unseal(state.data)
    : '{"notes":[],"categories":[],"settings":{"theme":"roxo"},"deletedNotes":[],"deletedCategories":[]}';
}));
ipcMain.on('vault:saveData', (event, json) => respond(event, () => {
  if (typeof json !== 'string' || Buffer.byteLength(json, 'utf8') > MAX_DATA_BYTES) {
    throw new Error('O cofre local chegou ao limite de 7 MB.');
  }
  const data = JSON.parse(json);
  if (!data || !Array.isArray(data.notes) || !Array.isArray(data.categories)) {
    throw new Error('Dados de notas incompletos.');
  }
  const state = readStore();
  state.data = seal(JSON.stringify(data));
  writeStore(state);
  return true;
}));
ipcMain.on('vault:getCloudConfig', event => respond(event, () => {
  const state = readStore();
  return state.cloud ? unseal(state.cloud) : '{}';
}));
ipcMain.on('vault:saveCloudConfig', (event, json) => respond(event, () => {
  const config = normalizeConfig(json);
  const state = readStore();
  state.cloud = seal(JSON.stringify(config));
  writeStore(state);
  return true;
}));
ipcMain.on('vault:encryptCloud', (event, json, password) => respond(event, () => encryptEnvelope(json, password)));
ipcMain.on('vault:decryptCloud', (event, text, password) => respond(event, () => decryptEnvelope(text, password)));
ipcMain.on('vault:exportBackup', (event, json, password) => respond(event, () => {
  const envelope = encryptEnvelope(json, password);
  const file = dialog.showSaveDialogSync(mainWindow, {
    title: 'Salvar backup criptografado',
    defaultPath: 'notas-uteis-backup.json',
    filters: [{ name: 'Backup do Notas Úteis', extensions: ['json'] }]
  });
  if (!file) return false;
  fs.writeFileSync(file, envelope, { encoding: 'utf8', mode: 0o600 });
  return true;
}));
ipcMain.on('vault:importBackup', (event, password) => respond(event, () => {
  const selection = dialog.showOpenDialogSync(mainWindow, {
    title: 'Selecionar backup criptografado',
    properties: ['openFile'],
    filters: [{ name: 'Backup do Notas Úteis', extensions: ['json'] }]
  });
  if (!selection || !selection.length) return '';
  const stat = fs.statSync(selection[0]);
  if (stat.size > MAX_BACKUP_BYTES) throw new Error('O arquivo ultrapassa 10 MB.');
  return decryptEnvelope(fs.readFileSync(selection[0], 'utf8'), password);
}));
ipcMain.on('vault:openTokenPage', event => respond(event, () => {
  shell.openExternal('https://github.com/settings/tokens/new?scopes=gist&description=Notas%20Uteis');
  return true;
}));

function createWindow() {
  mainWindow = new BrowserWindow({
    width: 1100,
    height: 820,
    minWidth: 760,
    minHeight: 600,
    backgroundColor: '#0b0820',
    autoHideMenuBar: true,
    title: 'Notas Úteis',
    icon: path.join(__dirname, 'icon.ico'),
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      contextIsolation: true,
      nodeIntegration: false,
      sandbox: true
    }
  });
  mainWindow.webContents.setWindowOpenHandler(({ url }) => {
    if (url.startsWith('https://github.com/settings/tokens/new?')) shell.openExternal(url);
    return { action: 'deny' };
  });
  const page = app.isPackaged
    ? path.join(__dirname, 'web', 'index.html')
    : path.join(__dirname, '..', 'app', 'src', 'main', 'assets', 'index.html');
  mainWindow.loadFile(page);
}

app.whenReady().then(createWindow);
app.on('window-all-closed', () => app.quit());
