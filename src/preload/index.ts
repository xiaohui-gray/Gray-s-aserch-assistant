import { contextBridge, ipcRenderer, type IpcRendererEvent } from 'electron'

const ALLOWED = [
  'app:',
  'search:',
  'player:',
  'view:',
  'llm:',
  'settings:',
  'sources:',
  'accounts:',
  'guard:',
  'feedback:',
  'picker:',
  'recent:'
  ,
  'update:'
]

const isAllowed = (channel: string): boolean => ALLOWED.some((p) => channel.startsWith(p))

// 壳窗口桥：只放行白名单前缀的通道
contextBridge.exposeInMainWorld('ls', {
  invoke: (channel: string, ...args: unknown[]): Promise<unknown> => {
    if (!isAllowed(channel)) return Promise.reject(new Error(`channel not allowed: ${channel}`))
    return ipcRenderer.invoke(channel, ...args)
  },
  on: (channel: string, listener: (...args: unknown[]) => void): (() => void) => {
    const handler = (_e: IpcRendererEvent, ...args: unknown[]): void => listener(...args)
    ipcRenderer.on(channel, handler)
    return () => ipcRenderer.removeListener(channel, handler)
  }
})
