import { EventEmitter } from 'node:events'
import { PassThrough } from 'node:stream'

import { describe, expect, it, vi } from 'vitest'

import { requestDictionary } from './dictionary-request'

const { request, lookup } = vi.hoisted(() => ({ request: vi.fn(), lookup: vi.fn() }))
vi.mock('node:https', async (original) => ({ ...await original<typeof import('node:https')>(), request }))
vi.mock('node:dns', async (original) => ({ ...await original<typeof import('node:dns')>(), lookup }))

const target = new URL('https://example.org/query')
const config = { method: 'GET', url: target.href } as const

function respond(statusCode: number, data: Buffer) {
  request.mockImplementationOnce((_url, options, receive) => {
    const req = new EventEmitter()
    return Object.assign(req, {
      end() {
        options.lookup(target.hostname, {}, (error: Error | null, address: string) => {
          if (error) return req.emit('error', error)
          expect(address).toBe('8.8.8.8')
          const response = Object.assign(new PassThrough(), { statusCode, headers: { 'content-type': 'text/html;charset=gbk' } })
          receive(response)
          response.end(data)
        })
      },
    })
  })
}

describe('dictionary HTTPS transport', () => {
  it('rejects mixed DNS answers at connection time and never follows redirects', async () => {
    lookup.mockImplementationOnce((_host, _options, done) => done(null, [{ address: '8.8.8.8', family: 4 }, { address: '::1', family: 6 }]))
    respond(200, Buffer.from('unused'))
    await expect(requestDictionary(target, config)).rejects.toMatchObject({ code: 'DICTIONARY_INVALID' })
    lookup.mockImplementation((_host, _options, done) => done(null, [{ address: '8.8.8.8', family: 4 }]))
    respond(302, Buffer.alloc(0))
    await expect(requestDictionary(target, config)).rejects.toMatchObject({ code: 'DICTIONARY_UPSTREAM', details: { status: 302 } })
    expect(request).toHaveBeenCalledTimes(2)
  })

  it('bounds response bytes and decodes the declared charset', async () => {
    lookup.mockImplementation((_host, _options, done) => done(null, [{ address: '8.8.8.8', family: 4 }]))
    respond(200, Buffer.alloc(2_000_001))
    await expect(requestDictionary(target, config)).rejects.toMatchObject({ code: 'DICTIONARY_UPSTREAM' })
    respond(200, Buffer.from([0xcb, 0xae]))
    await expect(requestDictionary(target, config)).resolves.toBe('水')
  })
})
