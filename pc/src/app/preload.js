const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('kinako', {
  pickFolder: () => ipcRenderer.invoke('pick-folder'),
  scanFolder: (folder) => ipcRenderer.invoke('scan-folder', folder),
  onScanProgress: (cb) => ipcRenderer.on('scan-progress', (_e, p) => cb(p)),
  getVersion: () => ipcRenderer.invoke('get-version'),
  loadState: () => ipcRenderer.invoke('load-state'),
  saveState: (state) => ipcRenderer.invoke('save-state', state),
  setMiniMode: (enabled, savedPos) => ipcRenderer.invoke('set-mini-mode', enabled, savedPos),
  onMiniMoved: (cb) => ipcRenderer.on('mini-moved', (_e, p) => cb(p)),
  onGlobalHotkey: (cb) => ipcRenderer.on('global-hotkey', (_e, a) => cb(a)),
  getHotkeyStatus: () => ipcRenderer.invoke('get-hotkey-status'),
});
