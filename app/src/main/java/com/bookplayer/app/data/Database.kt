package com.bookplayer.app.data

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

/** Bump when the scanner learns to read something new, so existing books are re-read once. */
const val CURRENT_SCAN_VERSION = 2

/**
 * One audiobook. Either a single file (typically .m4b) or a folder of files (typically .mp3).
 * [id] is the document URI of that file or folder.
 */
@Entity(tableName = "books")
data class Book(
    @PrimaryKey val id: String,
    val title: String,
    val author: String?,
    val coverPath: String?,
    val durationMs: Long,
    val fileCount: Int,
    /** Index of the file being listened to. */
    val currentFileIndex: Int = 0,
    /** Position inside the current file. */
    val positionMs: Long = 0,
    /** Position across the whole book, used for progress bars and bookmarks. */
    val progressMs: Long = 0,
    val lastPlayedAt: Long = 0,
    @ColumnInfo(defaultValue = "0") val finished: Boolean = false,
    @ColumnInfo(defaultValue = "0") val scanVersion: Int = CURRENT_SCAN_VERSION,
)

@Entity(tableName = "book_files", primaryKeys = ["bookId", "fileIndex"])
data class BookFile(
    val bookId: String,
    val fileIndex: Int,
    val uri: String,
    val name: String,
    val durationMs: Long,
)

/**
 * A chapter: either a chapter marker inside an .m4b file, or (for books made of several files
 * without markers) one whole file. [startMs] is the position inside file [fileIndex].
 */
@Entity(tableName = "chapters", primaryKeys = ["bookId", "chapterIndex"])
data class Chapter(
    val bookId: String,
    val chapterIndex: Int,
    val fileIndex: Int,
    val startMs: Long,
    val title: String,
)

@Entity(tableName = "bookmarks")
data class Bookmark(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: String,
    val fileIndex: Int,
    val positionMs: Long,
    val progressMs: Long,
    val label: String,
    val createdAt: Long = System.currentTimeMillis(),
)

@Dao
interface BookDao {
    @Query("SELECT * FROM books ORDER BY finished, lastPlayedAt DESC, title COLLATE NOCASE")
    fun observeBooks(): Flow<List<Book>>

    @Query("SELECT * FROM books WHERE id = :id")
    fun observeBook(id: String): Flow<Book?>

    @Query("SELECT * FROM books WHERE id = :id")
    suspend fun getBook(id: String): Book?

    @Query("SELECT * FROM books")
    suspend fun getAllBooks(): List<Book>

    @Query("SELECT * FROM books WHERE lastPlayedAt > 0 ORDER BY lastPlayedAt DESC LIMIT 1")
    suspend fun getLastPlayed(): Book?

    @Upsert
    suspend fun upsertBook(book: Book)

    @Query("DELETE FROM books WHERE id = :id")
    suspend fun deleteBook(id: String)

    @Query(
        "UPDATE books SET currentFileIndex = :fileIndex, positionMs = :positionMs, " +
            "progressMs = :progressMs, lastPlayedAt = :playedAt WHERE id = :id"
    )
    suspend fun saveProgress(id: String, fileIndex: Int, positionMs: Long, progressMs: Long, playedAt: Long)

    @Query("UPDATE books SET finished = :finished WHERE id = :id")
    suspend fun setFinished(id: String, finished: Boolean)

    @Query("SELECT * FROM book_files WHERE bookId = :bookId ORDER BY fileIndex")
    suspend fun getFiles(bookId: String): List<BookFile>

    @Query("SELECT * FROM book_files WHERE bookId = :bookId ORDER BY fileIndex")
    fun observeFiles(bookId: String): Flow<List<BookFile>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFiles(files: List<BookFile>)

    @Query("DELETE FROM book_files WHERE bookId = :bookId")
    suspend fun deleteFiles(bookId: String)

    @Query("SELECT * FROM chapters WHERE bookId = :bookId ORDER BY chapterIndex")
    fun observeChapters(bookId: String): Flow<List<Chapter>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertChapters(chapters: List<Chapter>)

    @Query("DELETE FROM chapters WHERE bookId = :bookId")
    suspend fun deleteChapters(bookId: String)

    @Query("SELECT * FROM bookmarks WHERE bookId = :bookId ORDER BY progressMs")
    fun observeBookmarks(bookId: String): Flow<List<Bookmark>>

    @Insert
    suspend fun insertBookmark(bookmark: Bookmark): Long

    @Query("DELETE FROM bookmarks WHERE id = :id")
    suspend fun deleteBookmark(id: Long)
}

@Database(
    entities = [Book::class, BookFile::class, Chapter::class, Bookmark::class],
    version = 2,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun bookDao(): BookDao

    companion object {
        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "bookplayer.db")
                .addMigrations(MIGRATION_1_2)
                .build()

        /** Adds chapters and the finished flag, keeping existing progress and bookmarks. */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE books ADD COLUMN finished INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE books ADD COLUMN scanVersion INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS chapters (bookId TEXT NOT NULL, chapterIndex INTEGER NOT NULL, " +
                        "fileIndex INTEGER NOT NULL, startMs INTEGER NOT NULL, title TEXT NOT NULL, " +
                        "PRIMARY KEY(bookId, chapterIndex))"
                )
            }
        }
    }
}
