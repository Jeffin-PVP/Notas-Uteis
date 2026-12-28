const fs = require('node:fs');
const path = require('node:path');

const source = path.join(__dirname, '..', 'app', 'src', 'main', 'assets', 'index.html');
const destination = path.join(__dirname, 'web', 'index.html');

fs.mkdirSync(path.dirname(destination), { recursive: true });
fs.copyFileSync(source, destination);
console.log('Copied the shared Android/Windows interface.');
