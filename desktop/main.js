/* Steel_RWE für Windows – gleiche App wie auf dem Tablet, mit Synchronisieren im WLAN */
const { app, BrowserWindow, ipcMain, shell, Menu } = require("electron");
const path = require("path");
const { createSync } = require("./syncserver.js");

let win = null, sync = null;
if(!app.requestSingleInstanceLock()) app.quit();

function createWindow(){
  win = new BrowserWindow({
    width: 1280, height: 900, title: "Steel_RWE", backgroundColor: "#eef1f7", icon: path.join(__dirname, "icon.png"),
    webPreferences: { preload: path.join(__dirname, "preload.js"), contextIsolation: true, webSecurity: false, sandbox: false }
  });
  Menu.setApplicationMenu(null);
  win.webContents.setWindowOpenHandler(({ url }) => { shell.openExternal(url); return { action: "deny" }; });
  win.loadFile(path.join(__dirname, "index.html"));
}

app.whenReady().then(() => {
  sync = createSync({ dir: path.join(app.getPath("userData"), "sync"), port: 47821,
    onIncoming(){ if(win) win.webContents.executeJavaScript("window.onSyncIncoming && window.onSyncIncoming()").catch(()=>{}); } });
  ipcMain.on("sync", (e, m, a) => {
    try{ const r = sync[m] ? sync[m](...(a||[])) : ""; e.returnValue = r === undefined ? "" : r; }
    catch(err){ e.returnValue = ""; }
  });
  createWindow();
});
app.on("second-instance", () => { if(win){ if(win.isMinimized()) win.restore(); win.focus(); } });
app.on("window-all-closed", () => { try{ sync && sync.stop(); }catch(e){} app.quit(); });
