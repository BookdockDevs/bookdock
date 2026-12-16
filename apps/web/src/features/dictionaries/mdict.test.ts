// @vitest-environment node
import { expect, it } from 'vitest'

import { dictionaryFixture } from '../../../../server/src/modules/dictionaries/dictionary-fixture'
import { openMDict } from './mdict'
import { decodeLzo, indexDigest } from './mdict-block'

function open(data: Buffer, resource = false) {
  return openMDict(async (start, length) => new Uint8Array(data.subarray(start, start + length)), resource)
}

it('reads across key blocks, follows redirects, expands styles and stops cycles', async () => {
  const dict = await open(dictionaryFixture({ a: '@@@LINK=run', b: 'last', loop: '@@@LINK=loop', run: '\x601\x60go' }, false, '1\n<b>\n</b>'))
  expect(await dict.lookup('running')).toEqual({ headword: 'run', html: '<b>go</b>' })
  expect((await dict.lookup('b')).html).toBe('last')
  expect((await dict.lookup('a')).html).toBe('<b>go</b>')
  expect((await dict.lookup('loop')).headword).toBeNull()
})

it('preserves binary resources and rejects truncated dictionaries', async () => {
  const data = dictionaryFixture({ '\\a.png': Buffer.from([255, 0, 1]) }, true)
  expect((await (await open(data, true)).find('a.png'))?.bytes).toEqual(Uint8Array.of(255, 0, 1))
  await expect(open(data.subarray(0, -1), true)).rejects.toThrow()
})

it('checks the index digest and rejects out-of-range LZO references', () => {
  expect(Buffer.from(indexDigest(new TextEncoder().encode('abc'))).toString('hex')).toBe('c14a12199c66e4ba84636b0f69144c77')
  const out = new Uint8Array(7)
  decodeLzo(Uint8Array.of(21, 97, 98, 99, 100, 76, 0, 17, 0, 0), out)
  expect(new TextDecoder().decode(out)).toBe('abcdabc')
  expect(() => decodeLzo(Uint8Array.of(64, 0), out)).toThrow()
})
