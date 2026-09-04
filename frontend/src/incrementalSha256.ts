/** Minimal incremental SHA-256 used for large recovery blobs without materialising them in memory. */
export class IncrementalSha256 {
  private static readonly K = new Uint32Array([
    0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
    0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
    0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
    0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
    0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
    0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
    0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
    0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2,
  ])

  private readonly state = new Uint32Array([
    0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a,
    0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19,
  ])
  private readonly block = new Uint8Array(64)
  private blockLength = 0
  private bytesLow = 0
  private bytesHigh = 0
  private finished = false

  update(chunk: Uint8Array) {
    if (this.finished) throw new Error('SHA-256 уже завершён')
    let offset = 0
    this.addLength(chunk.byteLength)
    while (offset < chunk.byteLength) {
      const copied = Math.min(64 - this.blockLength, chunk.byteLength - offset)
      this.block.set(chunk.subarray(offset, offset + copied), this.blockLength)
      this.blockLength += copied
      offset += copied
      if (this.blockLength === 64) {
        this.compress(this.block)
        this.blockLength = 0
      }
    }
    return this
  }

  digestHex() {
    if (!this.finished) this.finish()
    return Array.from(this.state, word => word.toString(16).padStart(8, '0')).join('')
  }

  private addLength(length: number) {
    const previous = this.bytesLow
    this.bytesLow = (this.bytesLow + length) >>> 0
    if (this.bytesLow < previous) this.bytesHigh = (this.bytesHigh + 1) >>> 0
    this.bytesHigh = (this.bytesHigh + Math.floor(length / 0x1_0000_0000)) >>> 0
  }

  private finish() {
    this.finished = true
    const lowBits = (this.bytesLow << 3) >>> 0
    const highBits = ((this.bytesHigh << 3) | (this.bytesLow >>> 29)) >>> 0
    this.block[this.blockLength++] = 0x80
    if (this.blockLength > 56) {
      this.block.fill(0, this.blockLength)
      this.compress(this.block)
      this.blockLength = 0
    }
    this.block.fill(0, this.blockLength, 56)
    this.writeUint32(this.block, 56, highBits)
    this.writeUint32(this.block, 60, lowBits)
    this.compress(this.block)
    this.blockLength = 0
  }

  private compress(block: Uint8Array) {
    const schedule = new Uint32Array(64)
    for (let index = 0; index < 16; index++) {
      const offset = index * 4
      schedule[index] = (
        (block[offset] << 24) | (block[offset + 1] << 16) |
        (block[offset + 2] << 8) | block[offset + 3]
      ) >>> 0
    }
    for (let index = 16; index < 64; index++) {
      const x = schedule[index - 15]
      const y = schedule[index - 2]
      const s0 = (this.rotateRight(x, 7) ^ this.rotateRight(x, 18) ^ (x >>> 3)) >>> 0
      const s1 = (this.rotateRight(y, 17) ^ this.rotateRight(y, 19) ^ (y >>> 10)) >>> 0
      schedule[index] = (schedule[index - 16] + s0 + schedule[index - 7] + s1) >>> 0
    }

    let [a, b, c, d, e, f, g, h] = this.state
    for (let index = 0; index < 64; index++) {
      const sigma1 = (this.rotateRight(e, 6) ^ this.rotateRight(e, 11) ^ this.rotateRight(e, 25)) >>> 0
      const choice = ((e & f) ^ (~e & g)) >>> 0
      const temp1 = (h + sigma1 + choice + IncrementalSha256.K[index] + schedule[index]) >>> 0
      const sigma0 = (this.rotateRight(a, 2) ^ this.rotateRight(a, 13) ^ this.rotateRight(a, 22)) >>> 0
      const majority = ((a & b) ^ (a & c) ^ (b & c)) >>> 0
      const temp2 = (sigma0 + majority) >>> 0
      h = g
      g = f
      f = e
      e = (d + temp1) >>> 0
      d = c
      c = b
      b = a
      a = (temp1 + temp2) >>> 0
    }

    this.state[0] = (this.state[0] + a) >>> 0
    this.state[1] = (this.state[1] + b) >>> 0
    this.state[2] = (this.state[2] + c) >>> 0
    this.state[3] = (this.state[3] + d) >>> 0
    this.state[4] = (this.state[4] + e) >>> 0
    this.state[5] = (this.state[5] + f) >>> 0
    this.state[6] = (this.state[6] + g) >>> 0
    this.state[7] = (this.state[7] + h) >>> 0
  }

  private rotateRight(value: number, bits: number) {
    return ((value >>> bits) | (value << (32 - bits))) >>> 0
  }

  private writeUint32(target: Uint8Array, offset: number, value: number) {
    target[offset] = value >>> 24
    target[offset + 1] = value >>> 16
    target[offset + 2] = value >>> 8
    target[offset + 3] = value
  }
}

export async function sha256BlobIncrementally(blob: Blob) {
  const digest = new IncrementalSha256()
  const reader = blob.stream().getReader()
  try {
    while (true) {
      const { done, value } = await reader.read()
      if (done) break
      if (value) digest.update(value)
    }
  } finally {
    reader.releaseLock()
  }
  return digest.digestHex()
}
