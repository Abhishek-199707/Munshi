// The Munshi window, and the card at the bottom of the screen that shows what a shortcut is doing
// and lets the user read the new text before it is inserted.
import { join } from 'node:path'
import { BrowserWindow, Notification, type Rectangle, screen, shell } from 'electron'
import type { AppState, PillState } from '../shared'
import { log, logError } from './log'

const PILL = { width: 480, height: 116 }
const PREVIEW = { width: 600, height: 280 }
const MARGIN = 16
const ANSWER_MS = 4000
const SHOW_FOR_MS = { ready: 4000, done: 2000, note: 6000, error: 6000 }

let main: BrowserWindow | undefined
let pill: BrowserWindow | undefined
let hidePill: NodeJS.Timeout | undefined
/** What the card shows now. */
let card: PillState | undefined
let answer: NodeJS.Timeout | undefined
let replaced = false
let losses: number[] = []
let quitting = false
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

// MARK: The card

/**
 * Created hidden at startup so that it appears at once when a shortcut is used. If it is lost, a new
 * one takes its place: without it the shortcuts would seem to do nothing.
 */
export function createPill(): void {
  const window = new BrowserWindow({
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
  pill = window
  // Above full-screen apps and the taskbar too.
  window.setAlwaysOnTop(true, 'screen-saver')
  window.setIgnoreMouseEvents(true)
  window.on('closed', () => losePill(window, 'window closed'))
  window.webContents.on('render-process-gone', (_e, { reason }) => losePill(window, `page ended (${reason})`))
  window.webContents.ipc.on('pill-ready', () => {
    if (card) window.webContents.send('pill', card)
  })
  window.webContents.ipc.on('pill-shown', () => {
    clearTimeout(answer)
    replaced = false
  })
  load(window, 'pill')
}

export const stopCard = (): void => void (quitting = true)

function losePill(window: BrowserWindow, why: string): void {
  if (pill !== window) return
  pill = undefined
  clearTimeout(answer)
  if (!window.isDestroyed()) window.destroy()
  if (quitting) return
  log(`card: ${why}`)
  // A card that keeps failing is left alone until the next shortcut.
  const now = Date.now()
  losses = [...losses.filter((time) => now - time < 60_000), now]
  if (losses.length > 3) {
    if (card) sayCardFailed()
    return
  }
  setTimeout(() => {
    if (!pill && !quitting) present()
  }, 100)
}

export function showPill(state: PillState): void {
  card = state
  present()
}

/** Shows `card`, if there is one, in a new window if need be. Never throws: that would stop the text too. */
function present(): void {
  clearTimeout(hidePill)
  try {
    if (!pill) createPill()
    if (!pill || !card) return
    const state = card
    const buttons = state.kind === 'working' || state.kind === 'preview'
    pill.webContents.send('pill', state)
    // Clicks go through to the app below, except while the card has buttons.
    pill.setIgnoreMouseEvents(!buttons)

    // The page then asks for the height that the text needs.
    if (state.kind !== 'preview') size = PILL
    else if (size.width !== PREVIEW.width) size = PREVIEW
    // Always in the same place, so the user knows where to look, and on the same screen while it is open.
    if (!pill.isVisible()) area = screen.getDisplayNearestPoint(screen.getCursorScreenPoint()).workArea
    placePill()
    if (!pill.isVisible()) pill.showInactive()
    pill.moveTop()
    if (state.kind !== 'working' && state.kind !== 'preview') hidePill = setTimeout(closePill, SHOW_FOR_MS[state.kind])
    clearTimeout(answer)
    answer = setTimeout(noAnswer, ANSWER_MS)
  } catch (e) {
    logError('card', e)
    sayCardFailed()
  }
}

/** The page did not say that it shows the card, so what the user sees is old or empty. */
function noAnswer(): void {
  if (!pill) return
  if (replaced) {
    log('card: the new page does not answer either')
    return sayCardFailed()
  }
  replaced = true
  losePill(pill, 'page does not answer')
}

function sayCardFailed(): void {
  if (!Notification.isSupported()) return
  const body = 'Munshi could not show its card. Quit Munshi from its icon near the clock and open it again.'
  new Notification({ title: 'Munshi', body }).show()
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
  card = undefined
  clearTimeout(hidePill)
  clearTimeout(answer)
  pill?.setIgnoreMouseEvents(true)
  pill?.hide()
}
