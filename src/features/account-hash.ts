import { sha256 } from '@noble/hashes/sha256'
import { bytesToHex } from '@noble/hashes/utils'

export function accountHash(account: string) {
  // Older Android App runtimes lack TextEncoder. Keep the existing UTF-8 cache key.
  const encoded = encodeURIComponent(account).match(/%[0-9A-F]{2}|./g) ?? []
  const bytes = Uint8Array.from(encoded, part => part.startsWith('%') ? Number.parseInt(part.slice(1), 16) : part.charCodeAt(0))
  return bytesToHex(sha256(bytes))
}
