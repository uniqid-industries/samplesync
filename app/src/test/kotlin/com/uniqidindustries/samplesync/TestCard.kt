package com.uniqidindustries.samplesync

import java.io.File
import java.net.Socket
import java.nio.file.Files
import java.nio.file.Path

/** The card of an OpenSSH server set up like the MPC, by toolchain/tests.sh. It runs on the same machine, so files are checked directly. */
object TestCard {
    val card: Path = Path.of("/media/CARD")
    val user: Path = card.resolve("MPC-Sample/Samples/User")
    val ours: Path = user.resolve("SampleSync")

    /** The host key as the server has it. Without it this is some other computer, where nothing may be emptied. */
    val key: String = System.getenv("MPC_HOST_KEY") ?: error("This needs the SSH server of toolchain/tests.sh")

    fun connect(known: String? = key) = MpcClient({ Socket("127.0.0.1", 2222) }, known)

    /** Back to a card with a few files that aren't the app's. */
    fun reset() {
        check(key.isNotEmpty())
        card.toFile().deleteRecursively()
        write(ours.resolve("loose.wav"), "1")
        write(user.resolve("Splice/Loops/FX/old.wav"), "2")
        write(user.resolve("Export/mix.wav"), "3")
        write(user.resolve("mine.wav"), "4")
        File("/media/EMPTY").mkdirs()
    }

    private fun write(p: Path, text: String) {
        Files.createDirectories(p.parent)
        Files.write(p, text.toByteArray())
    }

    /** Every file below it, with its content. */
    fun tree(root: Path): List<String> = root.toFile().walk().filter { it.isFile }.map { "${root.relativize(it.toPath())} ${sha(it.readBytes())}" }.sorted().toList()
}
