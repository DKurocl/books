package dev.dkurocl.books

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "books")
data class Book(
    @PrimaryKey val id: String,
    val title: String,
    val author: String,
    val importedAt: Long,
    val openedAt: Long = 0,
    val locator: String? = null,
    val coverId: Long? = null,
    @ColumnInfo(defaultValue = "0") val manga: Boolean = false
)

@Entity(
    tableName = "bookmarks",
    primaryKeys = ["bookId", "locator"],
    foreignKeys = [ForeignKey(
        entity = Book::class, parentColumns = ["id"], childColumns = ["bookId"],
        onDelete = ForeignKey.CASCADE
    )]
)
data class Bookmark(val bookId: String, val locator: String, val label: String, val savedAt: Long)

data class BookCoverKey(val id: String, val coverId: Long?)

@Dao
interface Catalog {
    @Query("SELECT * FROM books ORDER BY openedAt DESC, importedAt DESC, id")
    fun observe(): Flow<List<Book>>

    @Query("SELECT id, coverId FROM books")
    suspend fun coverKeys(): List<BookCoverKey>

    @Query("SELECT * FROM books WHERE id = :id")
    suspend fun find(id: String): Book?

    @Query("SELECT * FROM bookmarks WHERE bookId = :id ORDER BY savedAt DESC, locator")
    fun bookmarks(id: String): Flow<List<Bookmark>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun saveBookmark(bookmark: Bookmark)

    @Delete
    suspend fun removeBookmark(bookmark: Bookmark)

    @Query("UPDATE books SET coverId = :coverId WHERE id = :id")
    suspend fun setCover(id: String, coverId: Long?)

    @Query("DELETE FROM books WHERE id = :id")
    suspend fun remove(id: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun add(book: Book)

    @Query("UPDATE books SET openedAt = :time WHERE id = :id")
    suspend fun opened(id: String, time: Long)

    @Query("UPDATE books SET locator = :locator WHERE id = :id")
    suspend fun savePosition(id: String, locator: String)
}

@Database(
    entities = [Book::class, Bookmark::class], version = 4,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3), AutoMigration(from = 3, to = 4)]
)
abstract class BooksDatabase : RoomDatabase() {
    abstract fun catalog(): Catalog
}
