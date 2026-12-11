package io.healthassistant.android.data.cache

import java.io.File

/** Untouched bytes — for tests that only exercise the store's file bookkeeping. */
internal class PlainDocumentFileCodec : DocumentFileCodec {
    override fun write(
        file: File,
        bytes: ByteArray,
    ) = file.writeBytes(bytes)

    override fun read(file: File): ByteArray = file.readBytes()
}

/** Reversible stand-in for the Keystore cipher; fails on a plaintext file. */
internal class SealedDocumentFileCodec : DocumentFileCodec {
    override fun write(
        file: File,
        bytes: ByteArray,
    ) {
        file.writeBytes(SEAL + bytes.reversedArray())
    }

    override fun read(file: File): ByteArray {
        val raw = file.readBytes()
        if (raw.size < SEAL.size || !raw.copyOfRange(0, SEAL.size).contentEquals(SEAL)) {
            throw IllegalArgumentException("not sealed")
        }
        return raw.copyOfRange(SEAL.size, raw.size).reversedArray()
    }

    private companion object {
        val SEAL = "SEALED:".encodeToByteArray()
    }
}
