import { contextBridge, ipcRenderer } from 'electron'

// 平台视图桥：页面世界只能调这三个方法，且只能"上报"，不能反向操作壳
contextBridge.exposeInMainWorld('__ls', {
  reportState: (s: unknown): void => ipcRenderer.send('ls:player-state', s),
  reportMeta: (m: unknown): void => ipcRenderer.send('ls:player-meta', m),
  reportEplist: (d: unknown): void => ipcRenderer.send('ls:player-eplist', d),
  hideElement: (sel: string): void => ipcRenderer.send('ls:hide-element', sel),
  exitFullscreen: (): void => ipcRenderer.send('ls:exit-fullscreen')
})

// 壳 → 页面：通过 postMessage 跨世界传递（注入脚本在主世界监听 message 事件）
ipcRenderer.on('ls:overrides', (_e, sels: string[]) => {
  window.postMessage({ source: 'ls', type: 'overrides', sels }, '*')
})
