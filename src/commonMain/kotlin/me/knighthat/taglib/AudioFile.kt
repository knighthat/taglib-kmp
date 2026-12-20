package me.knighthat.taglib

/**
 * An open audio file whose tags and pictures can be read and edited.
 *
 * Changes to [tags] and [pictures] are kept in memory until [save]. Always [close] it.
 * Not thread-safe.
 */
public class AudioFile private constructor(
    private val native: NativeFile,
    private val readOnly: Boolean,
) : AutoCloseable {

    /** Audio properties, or `null` if the format provides none. */
    public val properties: AudioProperties? = native.audioProperties()

    /** Tag properties by TagLib key (see [TagKeys]); each key may have several values. */
    public val tags: MutableMap<String, List<String>> = LinkedHashMap(native.readProperties())
    private var tagSnapshot: Map<String, List<String>> = tags.toMap()

    private var loadedPictures: MutableList<Picture>? = null
    private var pictureSnapshot: List<Picture> = emptyList()

    /** Embedded pictures, loaded on first access. */
    public val pictures: MutableList<Picture>
        get() = loadedPictures ?: native.readPictures().toMutableList().also {
            loadedPictures = it
            pictureSnapshot = it.toList()
        }

    public var title: String? by single(TagKeys.TITLE)
    public var artist: String? by single(TagKeys.ARTIST)
    public var album: String? by single(TagKeys.ALBUM)
    public var albumArtist: String? by single(TagKeys.ALBUM_ARTIST)
    public var genre: String? by single(TagKeys.GENRE)
    public var date: String? by single(TagKeys.DATE)
    public var trackNumber: String? by single(TagKeys.TRACK_NUMBER)
    public var comment: String? by single(TagKeys.COMMENT)

    /**
     * Writes changed tags and pictures. Returns the tag keys the format cannot store.
     * For [AudioSource.Bytes] sources, read the result with [toByteArray].
     */
    public fun save(): List<String> {
        check(!readOnly) { "File was opened read-only" }
        var rejected: List<String> = emptyList()
        if (tags.toMap() != tagSnapshot) {
            rejected = native.writeProperties(tags.mapKeys { it.key.uppercase() })
        }
        val pics = loadedPictures
        if (pics != null && pics != pictureSnapshot) native.writePictures(pics)
        native.save()

        tags.clear()
        tags.putAll(native.readProperties())
        tagSnapshot = tags.toMap()
        if (pics != null) {
            val reloaded = native.readPictures()
            pics.clear()
            pics.addAll(reloaded)
            pictureSnapshot = reloaded
        }
        return rejected
    }

    /** The current content of an [AudioSource.Bytes] file, or `null` for other sources. */
    public fun toByteArray(): ByteArray? = native.bytes()

    override fun close(): Unit = native.close()

    private fun single(key: String) = object : kotlin.properties.ReadWriteProperty<Any?, String?> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>): String? =
            tags[key]?.firstOrNull()

        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: String?) {
            if (value.isNullOrEmpty()) tags.remove(key) else tags[key] = listOf(value)
        }
    }

    public companion object {
        /** @throws UnsupportedFormatException if TagLib does not recognise the content. */
        public fun open(
            source: AudioSource,
            readOnly: Boolean = false,
            readStyle: ReadStyle = ReadStyle.Average,
        ): AudioFile = AudioFile(openNativeFile(source, readOnly, readStyle), readOnly)

        public fun open(path: String, readOnly: Boolean = false): AudioFile =
            open(AudioSource.Path(path), readOnly)

        /** Applies [edit] to an in-memory copy of [data] and returns the saved result. */
        public fun editBytes(
            data: ByteArray,
            fileName: String? = null,
            edit: AudioFile.() -> Unit,
        ): ByteArray =
            open(AudioSource.Bytes(data, fileName)).use {
                it.edit()
                it.save()
                it.toByteArray() ?: error("no content")
            }
    }
}
