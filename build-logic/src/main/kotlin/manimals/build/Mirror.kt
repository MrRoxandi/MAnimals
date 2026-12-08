package manimals.build

import java.io.File

/** Makes the files of [copy] equal to those of [source]; returns the relative paths that differed. */
fun mirror(
    source: File,
    copy: File,
): List<String> {
    require(source.isDirectory) { "$source is not a directory" }

    fun files(root: File) =
        root
            .walk()
            .filter { it.isFile }
            .map { it.relativeTo(root).invariantSeparatorsPath }
            .toSet()

    val expected = files(source)
    val stale = files(copy) - expected
    val changed =
        expected.filter { path ->
            val target = copy.resolve(path)
            !target.isFile || !target.readBytes().contentEquals(source.resolve(path).readBytes())
        }
    stale.forEach { copy.resolve(it).delete() }
    changed.forEach { source.resolve(it).copyTo(copy.resolve(it), overwrite = true) }
    return (changed + stale).sorted()
}
