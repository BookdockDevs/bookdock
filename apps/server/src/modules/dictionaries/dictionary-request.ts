import { lookup } from 'node:dns'
import { request, type RequestOptions } from 'node:https'
import { BlockList } from 'node:net'

import type { DictionaryRule } from '@bookdock/shared'

import { AppError } from '../../middleware/error'
import { decodeResponseText } from '../integrations/personal-source-fetch'

const blocked = new BlockList()
for (const subnet of [
  '0.0.0.0/8', '10.0.0.0/8', '100.64.0.0/10', '127.0.0.0/8', '169.254.0.0/16', '172.16.0.0/12',
  '192.0.0.0/24', '192.0.2.0/24', '192.88.99.0/24', '192.168.0.0/16', '198.18.0.0/15',
  '198.51.100.0/24', '203.0.113.0/24', '224.0.0.0/3',
]) {
  const [address, bits] = subnet.split('/')
  blocked.addSubnet(address!, Number(bits))
}
const globalV6 = new BlockList()
globalV6.addSubnet('2000::', 3, 'ipv6')
blocked.addSubnet('2001::', 23, 'ipv6')
blocked.addSubnet('2001:db8::', 32, 'ipv6')
blocked.addSubnet('2002::', 16, 'ipv6')
blocked.addSubnet('3fff::', 20, 'ipv6')

export function isPublicDictionaryAddress(address: string, family: number) {
  if (family === 4) return !blocked.check(address)
  return family === 6 && globalV6.check(address, 'ipv6') && !blocked.check(address, 'ipv6')
}

type OnlineRequest = Extract<DictionaryRule, { kind: 'online' }>['request']

export function requestDictionary(url: URL, config: OnlineRequest, body?: string, signal?: AbortSignal): Promise<string> {
  const deadline = AbortSignal.timeout(10_000)
  return new Promise((resolve, reject) => {
    const options: RequestOptions & { autoSelectFamily: boolean } = {
      method: config.method,
      agent: false,
      signal: signal ? AbortSignal.any([signal, deadline]) : deadline,
      headers: {
        ...config.headers,
        'user-agent': 'Bookdock',
        'accept-encoding': 'identity',
        ...(body !== undefined ? { 'content-type': 'application/x-www-form-urlencoded' } : {}),
      },
      // Validate the actual socket lookup. A separate URL preflight would resolve twice.
      autoSelectFamily: false,
      lookup(host, _options, callback) {
        lookup(host, { all: true }, (error, addresses) => {
          if (error) return callback(error, '', 0)
          if (!addresses.length || addresses.some(({ address, family }) => !isPublicDictionaryAddress(address, family))) {
            return callback(new AppError('DICTIONARY_INVALID', 'Expected a public HTTPS destination'), '', 0)
          }
          const target = addresses.find((a) => a.family === 4) ?? addresses[0]!
          callback(null, target.address, target.family)
        })
      },
    }
    const req = request(url, options, (response) => {
      const status = response.statusCode ?? 0
      if (status < 200 || status >= 300 || (response.headers['content-encoding'] ?? 'identity') !== 'identity') {
        reject(new AppError('DICTIONARY_UPSTREAM', 'Unexpected dictionary response', { status }))
        response.destroy()
        return
      }
      const parts: Buffer[] = []
      let size = 0
      response.on('data', (chunk: Buffer) => {
        size += chunk.length
        if (size > 2_000_000) {
          reject(new AppError('DICTIONARY_UPSTREAM', 'Dictionary response too large'))
          response.destroy()
        } else parts.push(chunk)
      })
      response.on('error', () => reject(new AppError(deadline.aborted ? 'DICTIONARY_TIMEOUT' : 'DICTIONARY_UPSTREAM')))
      response.on('end', () => resolve(decodeResponseText(Buffer.concat(parts), response.headers['content-type'] ?? null)))
    })
    req.on('error', (err) => reject(err instanceof AppError ? err : new AppError(deadline.aborted ? 'DICTIONARY_TIMEOUT' : 'DICTIONARY_UPSTREAM')))
    req.end(body)
  })
}
