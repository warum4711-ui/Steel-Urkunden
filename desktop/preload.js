const { contextBridge, ipcRenderer } = require("electron");
const call = (m, ...a) => ipcRenderer.sendSync("sync", m, a);
contextBridge.exposeInMainWorld("SyncBridge", {
  syncPlatform: () => "Windows",
  syncDefaultName: () => call("defaultName"),
  syncStart: n => call("start", n),
  syncPeers: () => call("peers"),
  syncAddress: () => call("address"),
  syncPublishIndex: j => call("putIndex", j),
  syncPublishBewerb: (id, j) => call("putBewerb", id, j),
  syncTakeIncoming: () => call("takeIncoming")
});
