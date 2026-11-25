package dev.ndiaye.voicecam.app.voice

/** Buffer circular de quadros PCM16 de tamanho fixo, sem alocação depois de criado. */
class FrameRingBuffer(private val capacity: Int, private val frameSize: Int) {
    private val frames = Array(capacity) { ShortArray(frameSize) }
    private val lengths = IntArray(capacity)
    private var head = 0 // próxima posição de escrita
    var size = 0
        private set

    init {
        require(capacity > 0 && frameSize > 0)
    }

    fun push(frame: ShortArray, n: Int) {
        val len = minOf(n, frameSize)
        System.arraycopy(frame, 0, frames[head], 0, len)
        lengths[head] = len
        head = (head + 1) % capacity
        if (size < capacity) size++
    }

    /** Percorre do mais antigo para o mais recente. */
    inline fun forEach(block: (ShortArray, Int) -> Unit) {
        for (i in 0 until size) {
            val (f, n) = get(i)
            block(f, n)
        }
    }

    fun get(i: Int): Pair<ShortArray, Int> {
        require(i in 0 until size)
        val idx = (head - size + i + capacity) % capacity
        return frames[idx] to lengths[idx]
    }

    fun clear() {
        size = 0
        head = 0
    }
}
