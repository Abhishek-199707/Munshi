import { type ReactNode, useEffect, useRef, useState } from 'react'
import mark from '../../../shared/logo/munshi-icon.svg'
import { TONES, type Tone } from '../../core/tones'
import type { PillState } from '../../shared'

const WORKING = { fix: 'Fixing your text…', polish: 'Polishing your text…' }
const DONE = { fix: 'Your text is fixed', polish: 'Your text is polished' }
const FEELINGS: Record<Tone, string> = {
  original: 'Original',
  friendly: 'Friendly',
  polite: 'Polite',
  professional: 'Professional',
  confident: 'Confident',
  apologetic: 'Apologetic',
  excited: 'Excited',
}

type Preview = Extract<PillState, { kind: 'preview' }>
const LOADING = 'The AI model is loading first. This happens once after Munshi starts.'

function describe(state: Exclude<PillState, Preview>): { title: string; detail?: string } {
  switch (state.kind) {
    case 'working':
      return {
        title: WORKING[state.mode],
        detail: state.again
          ? 'Still working on it. Please wait.'
          : state.loading
            ? LOADING
            : state.ask
              ? 'You can read it before it is inserted.'
              : 'Stay in this window. Your text will change by itself.',
      }
    case 'done':
      return { title: DONE[state.mode] }
    case 'ready':
      return { title: 'Munshi is ready', detail: 'Select text, then press Ctrl+Alt+F to fix or Ctrl+Alt+P to polish.' }
    case 'note':
      return { title: 'Your text is ready', detail: state.message }
    case 'error':
      return { title: 'Nothing was changed', detail: state.message }
  }
}

export function Pill() {
  const [state, setState] = useState<PillState>()
  useEffect(() => window.munshi.onPill(setState), [])
  if (!state) return null
  if (state.kind === 'preview') return <PreviewPanel {...state} />

  const { title, detail } = describe(state)
  return (
    <div className="flex h-screen items-end p-2">
      <div
        role="status"
        className="relative flex w-full items-center gap-3 overflow-hidden rounded-2xl border border-white/20 bg-ink-900 px-4 py-3.5 text-white shadow-lg"
      >
        <img src={mark} alt="" className="size-11 shrink-0" />
        <div className="min-w-0 flex-1">
          <p className="text-[15px] font-semibold">{title}</p>
          {detail && <p className="line-clamp-2 text-[13px] leading-snug text-white/75">{detail}</p>}
        </div>
        {state.kind === 'working' ? (
          <>
            <Elapsed since={state.startedAt} />
            <PanelButton onClick={window.munshi.discard}>Cancel</PanelButton>
            <WorkingBar />
          </>
        ) : (
          <span className={`size-3 shrink-0 rounded-full ${state.kind === 'error' ? 'bg-marigold' : 'bg-green-400'}`} />
        )}
      </div>
    </div>
  )
}

/** The new text, to read before it is inserted. */
function PreviewPanel({ mode, tone, text, running, error, insertKeys, discardKeys }: Preview) {
  const panel = useRef<HTMLDivElement>(null)
  useEffect(() => {
    const element = panel.current
    if (!element) return
    // The window is as high as the panel, so that it covers nothing else.
    const observer = new ResizeObserver(() => window.munshi.setPreviewHeight(element.offsetHeight))
    observer.observe(element)
    return () => observer.disconnect()
  }, [])

  return (
    <div className="flex h-screen items-end">
      <div ref={panel} className="w-full shrink-0 p-2">
        <div className="relative overflow-hidden rounded-2xl border border-white/20 bg-ink-900 p-4 text-white shadow-lg">
          <div className="flex h-8 items-center gap-2.5">
            <img src={mark} alt="" className="size-8 shrink-0" />
            <p role="status" className="min-w-0 flex-1 truncate text-[15px] font-semibold">
              {running ? `Changing the feeling to ${FEELINGS[running.tone]}…` : DONE[mode]}
            </p>
            {running && <Elapsed since={running.startedAt} />}
          </div>

          <p
            key={tone}
            className={`mt-3 overflow-y-auto rounded-lg bg-white p-3 text-sm leading-relaxed break-words whitespace-pre-wrap text-ink-900 ${running ? 'opacity-50' : ''}`}
            style={{ maxHeight: Math.round(window.screen.availHeight * 0.4) }}
          >
            {text.trim()}
          </p>
          {running?.loading && <p className="mt-2 text-[13px] text-white/75">{LOADING}</p>}
          {error && (
            <p role="alert" className="mt-2 text-[13px] text-marigold">
              {error}
            </p>
          )}

          <p className="mt-3 text-[13px] text-white/75">What feeling do you want?</p>
          <div className="mt-1.5 flex flex-wrap gap-1.5">
            {TONES.map((name) => {
              const chosen = name === (running?.tone ?? tone)
              return (
                <button
                  key={name}
                  type="button"
                  aria-pressed={chosen}
                  onClick={() => window.munshi.chooseTone(name)}
                  className={`rounded-full px-2.5 py-1 text-[13px] font-medium ${chosen ? 'bg-marigold text-ink-900' : 'bg-white/10 hover:bg-white/20'}`}
                >
                  {FEELINGS[name]}
                </button>
              )
            })}
          </div>

          <div className="mt-4 flex justify-end gap-2">
            <PanelButton onClick={window.munshi.discard} keys={discardKeys}>
              Don't insert
            </PanelButton>
            <PanelButton primary disabled={running !== undefined} onClick={window.munshi.insert} keys={insertKeys}>
              Insert
            </PanelButton>
          </div>
          {running && <WorkingBar />}
        </div>
      </div>
    </div>
  )
}

interface PanelButtonProps {
  children: ReactNode
  onClick: () => void
  keys?: string
  primary?: boolean
  disabled?: boolean
}

function PanelButton({ children, onClick, keys, primary, disabled }: PanelButtonProps) {
  const look = primary ? 'bg-white text-ink-900 hover:bg-ink-100' : 'border border-white/30 hover:bg-white/10'
  return (
    <button
      type="button"
      disabled={disabled}
      onClick={() => onClick()}
      className={`shrink-0 rounded-lg px-4 py-1.5 text-sm font-medium disabled:opacity-40 ${look}`}
    >
      {children}
      {keys && <span className="ml-2 text-xs font-normal opacity-70">{keys}</span>}
    </button>
  )
}

const WorkingBar = () => <div className="working-bar absolute bottom-0 left-0 h-1 w-1/3 bg-marigold" />

/** Counting seconds show that Munshi is still working, however long the model takes. */
function Elapsed({ since }: { since: number }) {
  const [now, setNow] = useState(Date.now)
  useEffect(() => {
    const timer = setInterval(() => setNow(Date.now()), 250)
    return () => clearInterval(timer)
  }, [])
  return (
    <div className="flex shrink-0 items-center gap-2 text-[13px] tabular-nums text-white/75">
      <span className="size-5 animate-spin rounded-full border-[3px] border-white/20 border-t-marigold" />
      {Math.max(0, Math.floor((now - since) / 1000))} s
    </div>
  )
}
