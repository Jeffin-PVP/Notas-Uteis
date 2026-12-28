const { contextBridge, ipcRenderer } = require('electron');

function request(channel, ...args) {
  const result = ipcRenderer.sendSync(channel, ...args);
  if (result && typeof result === 'object' && result.error) throw new Error(result.error);
  return result;
}

contextBridge.exposeInMainWorld('Vault', {
  hasPin: () => request('vault:hasPin'),
  setPin: pin => request('vault:setPin', pin),
  verifyPin: pin => request('vault:verifyPin', pin),
  loadData: () => request('vault:loadData'),
  saveData: json => request('vault:saveData', json),
  biometricAvailable: () => false,
  biometricEnabled: () => false,
  setBiometricEnabled: enabled => {
    if (enabled) throw new Error('Biometria não está disponível no Windows.');
  },
  biometric: () => {},
  getCloudConfig: () => request('vault:getCloudConfig'),
  saveCloudConfig: json => request('vault:saveCloudConfig', json),
  encryptCloud: (json, password) => request('vault:encryptCloud', json, password),
  decryptCloud: (text, password) => request('vault:decryptCloud', text, password),
  exportBackup: (json, password) => request('vault:exportBackup', json, password),
  importBackup: password => request('vault:importBackup', password),
  openTokenPage: () => request('vault:openTokenPage')
});
