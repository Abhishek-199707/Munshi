import { expect, test } from 'vitest'
import { choosePlace, keepInside, left, MARGIN, type Rect, textRect } from '../src/core/place'

const WIDTH = 376
const NEEDED = 400
const screen: Rect = { x: 0, y: 0, width: 1536, height: 816 }
const line = (right: number, y: number): Rect => ({ x: 0, y, width: right, height: 20 })

/** Where the card is when it is as high as it may get. */
function card(area: Rect, text: Rect | undefined): Rect {
  const place = choosePlace(area, text, WIDTH, NEEDED)
  const y = place.edge === 'top' ? area.y + MARGIN : area.y + area.height - MARGIN - place.maxHeight
  return { x: left(area, place.side, WIDTH), y, width: WIDTH, height: place.maxHeight }
}

const overlap = (a: Rect, b: Rect): boolean =>
  a.x < b.x + b.width && b.x < a.x + a.width && a.y < b.y + b.height && b.y < a.y + a.height

test('is on the right, in the half of the screen without the text', () => {
  expect(choosePlace(screen, undefined, WIDTH, NEEDED)).toEqual({ side: 'right', edge: 'bottom', maxHeight: 784 })
  expect(choosePlace(screen, line(500, 100), WIDTH, NEEDED)).toEqual({ side: 'right', edge: 'bottom', maxHeight: 784 })
  expect(choosePlace(screen, line(500, 700), WIDTH, NEEDED)).toEqual({ side: 'right', edge: 'top', maxHeight: 784 })
})

test('text up to the far right of a maximised window stays free', () => {
  expect(choosePlace(screen, line(1520, 100), WIDTH, NEEDED)).toMatchObject({ side: 'right', edge: 'bottom' })
  expect(choosePlace(screen, line(1520, 700), WIDTH, NEEDED)).toMatchObject({ side: 'right', edge: 'top' })
})

test('takes the left side when the right has no room above or below the text', () => {
  const window = { x: 700, y: 300, width: 800, height: 20 }
  expect(choosePlace(screen, { ...window, y: 390 }, WIDTH, NEEDED)).toMatchObject({ side: 'left', maxHeight: 784 })
})

test.each([
  ['100%', { x: 0, y: 0, width: 1920, height: 1032 }],
  ['a second screen on the left', { x: -1920, y: -200, width: 1920, height: 1040 }],
  ['a taskbar at the top', { x: 0, y: 48, width: 1536, height: 816 }],
  ['a taskbar on the right', { x: 0, y: 0, width: 1456, height: 864 }],
])('never leaves the screen or covers the text: %s', (_name, area) => {
  for (let y = area.y; y <= area.y + area.height - 20; y += 20) {
    for (const right of [200, 900, area.width]) {
      const text = { x: area.x, y, width: right, height: 20 }
      const at = card(area, text)
      expect(keepInside(area, at)).toEqual(at)
      const room = Math.max(y - area.y, area.y + area.height - y - 20) - 2 * MARGIN
      if (right < area.width || room >= NEEDED) expect(overlap(at, text)).toBe(false)
    }
  }
})

test('on a tiny screen the card stays usable', () => {
  const tiny = { x: 0, y: 0, width: 800, height: 420 }
  expect(choosePlace(tiny, line(790, 200), WIDTH, NEEDED)).toMatchObject({ side: 'right', maxHeight: 388 })
})

test('the text ends at the text cursor, or else at the mouse', () => {
  const window = { x: 100, y: 100, width: 800, height: 600 }
  const caret = { x: 500, y: 300, width: 1, height: 18 }
  expect(textRect(window, caret, { x: 0, y: 0 })).toEqual({ x: 100, y: 300, width: 401, height: 18 })
  expect(textRect(window, undefined, { x: 400, y: 200 })).toEqual({ x: 100, y: 188, width: 300, height: 24 })
  expect(textRect(window, { ...caret, x: 5000 }, { x: 400, y: 200 })).toMatchObject({ y: 188 })
  expect(textRect(window, undefined, { x: 5, y: 5 })).toBeUndefined()
})

test('a dragged card stays on the screen', () => {
  expect(keepInside(screen, { x: 5000, y: -50, width: 376, height: 300 })).toEqual({ x: 1160, y: 0, width: 376, height: 300 })
})
