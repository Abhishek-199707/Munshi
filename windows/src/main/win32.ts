// The few Windows calls Electron does not offer: key presses, the raw clipboard (clipboard.ts), and a
// job object that ends the engine together with Munshi. Off Windows (tests) only killWithParent may be called.
import koffi from 'koffi'
import { MunshiError } from '../core/error'
import type { Rect } from '../core/place'

const isWindows = process.platform === 'win32'

function load() {
  const user32 = koffi.load('user32.dll')
  const kernel32 = koffi.load('kernel32.dll')
  return {
    SendInput: user32.func('uint32 __stdcall SendInput(uint32 count, void *inputs, int size)'),
    GetAsyncKeyState: user32.func('int16 __stdcall GetAsyncKeyState(int key)'),
    GetForegroundWindow: user32.func('intptr __stdcall GetForegroundWindow()'),
    SetForegroundWindow: user32.func('int __stdcall SetForegroundWindow(intptr window)'),
    GetGUIThreadInfo: user32.func('int __stdcall GetGUIThreadInfo(uint32 thread, _Inout_ uint8 *info)'),
    GetWindowRect: user32.func('int __stdcall GetWindowRect(intptr window, _Out_ uint8 *rect)'),
    ClientToScreen: user32.func('int __stdcall ClientToScreen(intptr window, _Inout_ uint8 *point)'),
    IsWindow: user32.func('int __stdcall IsWindow(intptr window)'),
    IsHungAppWindow: user32.func('int __stdcall IsHungAppWindow(intptr window)'),
    GetWindowThreadProcessId: user32.func('uint32 __stdcall GetWindowThreadProcessId(intptr window, void *process)'),
    AttachThreadInput: user32.func('int __stdcall AttachThreadInput(uint32 thread, uint32 to, int attach)'),
    GetCurrentThreadId: kernel32.func('uint32 __stdcall GetCurrentThreadId()'),
    IsIconic: user32.func('int __stdcall IsIconic(intptr window)'),
    ShowWindow: user32.func('int __stdcall ShowWindow(intptr window, int command)'),
    GetClipboardSequenceNumber: user32.func('uint32 __stdcall GetClipboardSequenceNumber()'),
    RegisterClipboardFormatW: user32.func('uint32 __stdcall RegisterClipboardFormatW(str16 name)'),
    OpenClipboard: user32.func('int __stdcall OpenClipboard(intptr owner)'),
    EmptyClipboard: user32.func('int __stdcall EmptyClipboard()'),
    EnumClipboardFormats: user32.func('uint32 __stdcall EnumClipboardFormats(uint32 previous)'),
    GetClipboardData: user32.func('intptr __stdcall GetClipboardData(uint32 format)'),
    SetClipboardData: user32.func('intptr __stdcall SetClipboardData(uint32 format, intptr memory)'),
    CloseClipboard: user32.func('int __stdcall CloseClipboard()'),
    GlobalAlloc: kernel32.func('intptr __stdcall GlobalAlloc(uint32 flags, size_t bytes)'),
    GlobalLock: kernel32.func('void * __stdcall GlobalLock(intptr memory)'),
    GlobalUnlock: kernel32.func('int __stdcall GlobalUnlock(intptr memory)'),
    GlobalSize: kernel32.func('size_t __stdcall GlobalSize(intptr memory)'),
    GlobalFree: kernel32.func('intptr __stdcall GlobalFree(intptr memory)'),
    copyIn: kernel32.func('RtlMoveMemory', 'void', ['void *', 'const uint8 *', 'size_t']),
    copyOut: kernel32.func('RtlMoveMemory', 'void', [koffi.out('uint8 *'), 'void *', 'size_t']),
    CreateJobObjectW: kernel32.func('intptr __stdcall CreateJobObjectW(void *attributes, void *name)'),
    SetInformationJobObject: kernel32.func(
      'int __stdcall SetInformationJobObject(intptr job, int kind, void *info, uint32 length)',
    ),
    AssignProcessToJobObject: kernel32.func('int __stdcall AssignProcessToJobObject(intptr job, intptr process)'),
    OpenProcess: kernel32.func('intptr __stdcall OpenProcess(uint32 access, int inherit, uint32 pid)'),
    CloseHandle: kernel32.func('int __stdcall CloseHandle(intptr handle)'),
  }
}

let loaded: ReturnType<typeof load> | undefined
export const api = (): ReturnType<typeof load> => (loaded ??= load())

// MARK: Keyboard

const VK_CONTROL = 0x11
const MODIFIERS = [0x10, VK_CONTROL, 0x12, 0x5b, 0x5c] // Shift, Ctrl, Alt, left and right Windows
const KEYS = { C: { vk: 0x43, scan: 0x2e }, V: { vk: 0x56, scan: 0x2f } }

export const modifiersHeld = (): boolean => MODIFIERS.some((key) => (api().GetAsyncKeyState(key) & 0x8000) !== 0)

/** Presses Ctrl+C or Ctrl+V in whatever window is in front. */
export function pressCtrl(key: keyof typeof KEYS): void {
  const SIZE = 40 // sizeof(INPUT) on 64-bit Windows
  const KEYUP = 0x0002
  const control = { vk: VK_CONTROL, scan: 0x1d }
  const events = [
    { ...control, flags: 0 },
    { ...KEYS[key], flags: 0 },
    { ...KEYS[key], flags: KEYUP },
    { ...control, flags: KEYUP },
  ]
  const inputs = Buffer.alloc(SIZE * events.length)
  events.forEach(({ vk, scan, flags }, i) => {
    inputs.writeUInt32LE(1, i * SIZE) // INPUT_KEYBOARD
    inputs.writeUInt16LE(vk, i * SIZE + 8)
    inputs.writeUInt16LE(scan, i * SIZE + 10)
    inputs.writeUInt32LE(flags, i * SIZE + 12)
  })
  if (api().SendInput(events.length, inputs, SIZE) !== events.length) {
    throw new MunshiError('Windows did not let Munshi use the keyboard in this app.')
  }
}

// MARK: Windows

export const foregroundWindow = (): number => Number(api().GetForegroundWindow())

/** The window in front and, when its app tells Windows, the text cursor in it. In physical pixels. */
export function frontWindowAndCaret(): { window: Rect; caret?: Rect } | undefined {
  const w = api()
  const rect = Buffer.alloc(16)
  const readRect = (b: Buffer, at: number): Rect => {
    const [x, y, right, bottom] = [0, 4, 8, 12].map((offset) => b.readInt32LE(at + offset))
    return { x, y, width: right - x, height: bottom - y }
  }
  const front = foregroundWindow()
  if (!front || !w.GetWindowRect(front, rect)) return undefined
  const window = readRect(rect, 0)

  const info = Buffer.alloc(72) // GUITHREADINFO
  info.writeUInt32LE(info.length, 0)
  const owner = w.GetWindowThreadProcessId(front, null)
  const holder = w.GetGUIThreadInfo(owner, info) ? Number(info.readBigInt64LE(48)) : 0
  if (!holder) return { window }
  const caret = readRect(info, 56)
  const point = Buffer.alloc(8)
  point.writeInt32LE(caret.x, 0)
  point.writeInt32LE(caret.y, 4)
  if (!caret.height || !w.ClientToScreen(holder, point)) return { window }
  return { window, caret: { ...caret, x: point.readInt32LE(0), y: point.readInt32LE(4) } }
}

export const windowExists = (window: number): boolean => api().IsWindow(window) !== 0

/** Asks Windows to bring a window to the front. It can refuse, so check `foregroundWindow` afterwards. */
export function bringToFront(window: number): void {
  const w = api()
  if (w.IsIconic(window)) w.ShowWindow(window, 9) // SW_RESTORE
  if (w.SetForegroundWindow(window) && foregroundWindow() === window) return
  // Windows only lets the program that the user is working in do this, so join its input for a moment.
  const front = foregroundWindow()
  if (!front || w.IsHungAppWindow(front)) return
  const thread = w.GetCurrentThreadId()
  const other = w.GetWindowThreadProcessId(front, null)
  if (!other || other === thread || !w.AttachThreadInput(thread, other, 1)) return
  w.SetForegroundWindow(window)
  w.AttachThreadInput(thread, other, 0)
}

// MARK: Engine process

let job = 0

/** Windows ends the process when Munshi ends, even after a crash, so no engine is left holding memory. */
export function killWithParent(pid: number): void {
  if (!isWindows) return
  const w = api()
  if (!job) {
    job = Number(w.CreateJobObjectW(null, null))
    const info = Buffer.alloc(144) // JOBOBJECT_EXTENDED_LIMIT_INFORMATION
    info.writeUInt32LE(0x2000, 16) // JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE
    w.SetInformationJobObject(job, 9, info, info.length)
  }
  const child = w.OpenProcess(0x0101, 0, pid) // PROCESS_SET_QUOTA | PROCESS_TERMINATE
  if (!child) return
  w.AssignProcessToJobObject(job, child)
  w.CloseHandle(child)
}
