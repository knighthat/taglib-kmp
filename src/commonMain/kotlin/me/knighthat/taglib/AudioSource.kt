package me.knighthat.taglib

/** Where an [AudioFile] reads from (and saves to). */
public sealed interface AudioSource {
    /** A file path. Edits are written to the file on [AudioFile.save]. */
    public class Path(public val path: String) : AudioSource

    /**
     * In-memory content. The array is copied; read the result with [AudioFile.toByteArray].
     *
     * [fileName] is optional and only its extension is used. Most formats are detected from
     * content, but some (tracker modules: `.mod`, `.s3m`, `.xm`, `.it`) can only be
     * recognised by extension. Note that a known extension takes priority over content.
     */
    public class Bytes(public val data: ByteArray, public val fileName: String? = null) : AudioSource

    /**
     * An open POSIX file descriptor. It is duplicated, so the caller keeps ownership of [fd].
     * Not available on Windows. A descriptor has no file name, so formats that can only be
     * detected by extension (tracker modules) cannot be opened this way.
     */
    public class FileDescriptor(public val fd: Int) : AudioSource
}

/** How thoroughly audio properties are computed. */
public enum class ReadStyle { Fast, Average, Accurate }

/** Technical audio properties; a value of 0 means "unknown". */
public data class AudioProperties(
    val lengthMillis: Int,
    val bitrate: Int,
    val sampleRate: Int,
    val channels: Int,
)

/** An embedded picture (cover art). Equality compares the picture bytes. */
public class Picture(
    public val data: ByteArray,
    public val mimeType: String,
    public val description: String = "",
    public val type: String = "Front Cover",
) {
    override fun equals(other: Any?): Boolean =
        other is Picture && mimeType == other.mimeType && description == other.description &&
            type == other.type && data.contentEquals(other.data)

    override fun hashCode(): Int {
        var h = data.contentHashCode()
        h = 31 * h + mimeType.hashCode()
        h = 31 * h + description.hashCode()
        return 31 * h + type.hashCode()
    }

    override fun toString(): String = "Picture($type, $mimeType, ${data.size} bytes)"
}

/** Well-known property keys (TagLib's upper-case, format-independent names). */
public object TagKeys {
    public const val TITLE: String = "TITLE"
    public const val ARTIST: String = "ARTIST"
    public const val ALBUM: String = "ALBUM"
    public const val ALBUM_ARTIST: String = "ALBUMARTIST"
    public const val GENRE: String = "GENRE"
    public const val DATE: String = "DATE"
    public const val TRACK_NUMBER: String = "TRACKNUMBER"
    public const val DISC_NUMBER: String = "DISCNUMBER"
    public const val COMPOSER: String = "COMPOSER"
    public const val COMMENT: String = "COMMENT"
    public const val LYRICS: String = "LYRICS"
}

/** Base class of every exception this library throws for a file it cannot work with. */
public open class TagLibException(message: String) : Exception(message)

/**
 * A problem with the file itself. Programmer errors are not this: a path that is a
 * directory throws [IllegalArgumentException], saving a read-only file [IllegalStateException].
 */
public open class TagLibIOException(message: String) : TagLibException(message)

/** The path does not exist. */
public class FileNotFoundException(message: String) : TagLibIOException(message)

/** The file cannot be read, or cannot be written when opened for writing. */
public class FileAccessDeniedException(message: String) : TagLibIOException(message)

/** TagLib does not recognise the content as any supported format. */
public class UnsupportedFormatException(message: String) : TagLibIOException(message)

/**
 * The file name claims a supported format (e.g. `.mp3`), but TagLib cannot read the content.
 * Without such a name, unreadable content is an [UnsupportedFormatException] instead.
 */
public class CorruptedFileException(message: String) : TagLibIOException(message)
