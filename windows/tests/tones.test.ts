import { expect, test } from 'vitest'
import { systemPrompt } from '../src/core/refinement'
import { isTone, refineWithTone, tonePrompt, TONES } from '../src/core/tones'

const feelings = TONES.filter((t) => t !== 'original')

test('only the known names are feelings', () => {
  for (const tone of TONES) expect(isTone(tone)).toBe(true)
  for (const other of ['Friendly', 'toString', '', undefined, 3, ['friendly']]) expect(isTone(other)).toBe(false)
})

test('original sends exactly the Fix and Polish instructions', async () => {
  for (const mode of ['fix', 'polish'] as const) {
    let sent: string[] = []
    await refineWithTone('helo', mode, 'original', async (...messages) => {
      sent = messages
      return 'Hello'
    })
    expect(sent).toEqual([systemPrompt[mode], '<text>\nhelo\n</text>'])
  }
})

test.each(feelings)('%s has its own instructions, and keeps the language only after Fix', async (tone) => {
  let sent: string[] = []
  const result = await refineWithTone(' helo\n', 'fix', tone, async (...messages) => {
    sent = messages
    return 'Hello there!'
  })
  expect(sent).toEqual([tonePrompt('fix', tone), '<text>\nhelo\n</text>'])
  expect(result).toBe(' Hello there!\n')
  expect(tonePrompt('fix', tone)).toMatch(/never translate/)
  expect(tonePrompt('polish', tone)).toMatch(/express it in English/)
  expect(tonePrompt('polish', tone)).not.toMatch(/never translate/)
})

test('every feeling is different', () => {
  expect(new Set(feelings.map((tone) => tonePrompt('fix', tone))).size).toBe(feelings.length)
})

test('a feeling may change the length as much as Polish, but not answer the text', async () => {
  const input = 'a'.repeat(100)
  const reply = (length: number) => refineWithTone(input, 'fix', 'polite', async () => 'b'.repeat(length))
  await expect(reply(340)).resolves.toHaveLength(340)
  await expect(reply(341)).rejects.toThrow('not an edit')
})
