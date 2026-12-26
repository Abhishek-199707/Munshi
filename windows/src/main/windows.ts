// The Munshi window, and the card at the bottom of the screen that shows what a shortcut is doing
// and lets the user read the new text before it is inserted.
import { join } from 'node:path'
import { BrowserWindow, type Rectangle, screen, shell } from 'electron'
import type { AppState, PillState } from '../shared'

const PILL = { width: 480, height: 116 }
const PREVIEW = { width: 600, height: 280 }
const MARGIN = 16
const SHOW_FOR_MS = { ready: 4000, done: 2000, note: 6000, error: 6000 }

let main: BrowserWindow | undefined
let pill: BrowserWindow | undefined
let hidePill: NodeJS.Timeout | undefined
let area: Rectangle
let size = PILL

const webPreferences = { preload: join(__dirname, '../preload/index.js'), sandbox: true, contextIsolation: true }

function load(window: BrowserWindow, view: 'main' | 'pill'): void {
  // The pages are the app's own: they never navigate or open windows.
  window.webContents.on('will-navigate', (event) => event.preventDefault())
  window.webContents.setWindowOpenHandler(({ url }) => {
    if (url.startsWith('https://')) void shell.openExternal(url)
    return { action: 'deny' }
  })
  const devServer = process.env.ELECTRON_RENDERER_URL
  if (devServer) void window.loadURL(`${devServer}#${view}`)
  else void window.loadFile(join(__dirname, '../renderer/index.html'), { hash: view })
}

export function showMainWindow(): void {
  if (main) {
    if (main.isMinimized()) main.restore()
    main.show()
    main.focus()
    return
  }
  main = new BrowserWindow({
    title: 'Munshi',
    width: 560,
    height: 680,
    useContentSize: true,
    resizable: false,
    maximizable: false,
    autoHideMenuBar: true,
    backgroundColor: '#f8f8fc',
    show: false,
    webPreferences,
  })
  main.once('ready-to-show', () => main?.show())
  main.on('closed', () => (main = undefined))
  load(main, 'main')
}

export const closeMainWindow = (): void => main?.close()
export const sendState = (state: AppState): void => main?.webContents.send('state', state)

/** Created hidden at startup so that it appears at once when a shortcut is used. */
export function createPill(): void {
  pill = new BrowserWindow({
    ...PILL,
    show: false,
    frame: false,
    transparent: true,
    resizable: false,
    skipTaskbar: true,
    alwaysOnTop: true,
    // It must never take the focus from the app the user is typing in.
    focusable: false,
    webPreferences: { ...webPreferences, backgroundThrottling: false },
  })
  // Above full-screen apps and the taskbar too.
  pill.setAlwaysOnTop(true, 'screen-saver')
  pill.setIgnoreMouseEvents(true)
  load(pill, 'pill')
}

export function showPill(state: PillState): void {
  if (!pill) return
  clearTimeout(hidePill)
  pill.webContents.send('pill', state)
  // Clicks go through to the app below, except while the card has buttons.
  pill.setIgnoreMouseEvents(state.kind !== 'working' && state.kind !== 'preview')

  // The page then asks for the height that the text needs.
  if (state.kind !== 'preview') size = PILL
  else if (size.width !== PREVIEW.width) size = PREVIEW
  // Always in the same place, so the user knows where to look, and on the same screen while it is open.
  if (!pill.isVisible()) area = screen.getDisplayNearestPoint(screen.getCursorScreenPoint()).workArea
  placePill()
  if (!pill.isVisible()) pill.showInactive()
  pill.moveTop()
  if (state.kind !== 'working' && state.kind !== 'preview') hidePill = setTimeout(closePill, SHOW_FOR_MS[state.kind])
}

export function setPreviewHeight(height: number): void {
  if (!pill?.isVisible() || size.width !== PREVIEW.width) return
  size = { ...size, height: Math.round(Math.max(PILL.height, Math.min(height, area.height - 2 * MARGIN))) }
  placePill()
}

/** Bottom centre, above the taskbar. */
function placePill(): void {
  const next = {
    ...size,
    x: Math.round(area.x + (area.width - size.width) / 2),
    y: area.y + area.height - size.height - MARGIN,
  }
  const now = pill?.getBounds()
  if (now?.x !== next.x || now.y !== next.y || now.width !== next.width || now.height !== next.height) pill?.setBounds(next)
}

export function closePill(): void {
  clearTimeout(hidePill)
  pill?.setIgnoreMouseEvents(true)
  pill?.hide()
}
