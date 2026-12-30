// Where the card goes, so that it does not cover the text the user is working on.

export interface Rect {
  x: number
  y: number
  width: number
  height: number
}

export interface Place {
  side: 'right' | 'left'
  /** The edge of the screen it stays at when its height changes. */
  edge: 'top' | 'bottom'
  /** How high it can get without covering the text. */
  maxHeight: number
}

export const MARGIN = 16

/**
 * What is known of where the text is: from the left of its window to the text cursor, or else to the
 * mouse, on that line. Windows does not say where the rest of a selection is.
 */
export function textRect(window: Rect, caret: Rect | undefined, mouse: { x: number; y: number }): Rect | undefined {
  const inside = (p: { x: number; y: number }): boolean =>
    p.x >= window.x && p.x <= window.x + window.width && p.y >= window.y && p.y <= window.y + window.height
  const end = caret && inside(caret) ? caret : { x: mouse.x, y: mouse.y - 12, width: 0, height: 24 }
  if (!inside(end)) return undefined
  return { x: window.x, y: end.y, width: end.x + end.width - window.x, height: end.height }
}

/**
 * On the right, in the half of the screen where the text is not. `needed` is the height with which
 * everything in the card can be used. The left side is only for when the right has no room.
 */
export function choosePlace(area: Rect, text: Rect | undefined, width: number, needed: number): Place {
  const full = area.height - 2 * MARGIN
  if (!text) return { side: 'right', edge: 'bottom', maxHeight: full }

  const above = text.y - area.y - 2 * MARGIN
  const below = area.y + area.height - (text.y + text.height) - 2 * MARGIN
  const edges = below >= above ? (['bottom', 'top'] as const) : (['top', 'bottom'] as const)
  const places = (['right', 'left'] as const).flatMap((side) =>
    edges.map((edge): Place => {
      const x = left(area, side, width)
      const beside = x >= text.x + text.width + MARGIN || x + width + MARGIN <= text.x
      return { side, edge, maxHeight: beside ? full : Math.min(full, edge === 'top' ? above : below) }
    }),
  )
  const fitting = places.find((place) => place.maxHeight >= needed)
  // On a tiny screen something has to give, and the buttons must stay in reach.
  return fitting ?? { ...places[0], maxHeight: Math.min(full, needed) }
}

export const left = (area: Rect, side: Place['side'], width: number): number =>
  side === 'right' ? area.x + area.width - width - MARGIN : area.x + MARGIN

/** Keeps something the user dragged on the screen. */
export const keepInside = (area: Rect, { x, y, width, height }: Rect): Rect => ({
  x: Math.max(area.x, Math.min(x, area.x + area.width - width)),
  y: Math.max(area.y, Math.min(y, area.y + area.height - height)),
  width,
  height,
})
