import { contextBridge, ipcRenderer, type IpcRendererEvent } from 'electron'
import type { MunshiApi } from '../shared'

function listen<T>(channel: string, listener: (value: T) => void): () => void {
  const handler = (_event: IpcRendererEvent, value: T): void => listener(value)
  ipcRenderer.on(channel, handler)
  return () => ipcRenderer.off(channel, handler)
}

const api: MunshiApi = {
  getState: () => ipcRenderer.invoke('get-state'),
  onState: (listener) => listen('state', listener),
  onPill: (listener) => listen('pill', listener),
  download: (id) => ipcRenderer.send('download', id),
  cancelDownload: () => ipcRenderer.send('cancel-download'),
  useModel: (id) => ipcRenderer.send('use-model', id),
  setStartWithWindows: (on) => ipcRenderer.send('start-with-windows', on),
  setAskBeforeInserting: (on) => ipcRenderer.send('ask-before-inserting', on),
  chooseTone: (tone) => ipcRenderer.send('choose-tone', tone),
  insert: () => ipcRenderer.send('insert'),
  discard: () => ipcRenderer.send('discard'),
  setPreviewHeight: (height) => ipcRenderer.send('preview-height', height),
  closeWindow: () => ipcRenderer.send('close-window'),
}

contextBridge.exposeInMainWorld('munshi', api)
