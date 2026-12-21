const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('kinako', {
  pickFolder: () => ipcRenderer.invoke('pick-folder'),
  scanFolder: (folder) => ipcRenderer.invoke('scan-folder', folder),
  onScanProgress: (cb) => ipcRenderer.on('scan-progress', (_e, p) => cb(p)),
  getVersion: () => ipcRenderer.invoke('get-version'),
  loadState: () => ipcRenderer.invoke('load-state'),
  saveState: (state) => ipcRenderer.invoke('save-state', state),
});
