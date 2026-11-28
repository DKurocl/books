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
    val locator: String? = null
)

@Dao
interface Catalog {
    @Query("SELECT * FROM books ORDER BY openedAt DESC, importedAt DESC, id")
    fun observe(): Flow<List<Book>>

    @Query("SELECT * FROM books WHERE id = :id")
    suspend fun find(id: String): Book?

    @Query("SELECT id FROM books")
    suspend fun ids(): List<String>

    @Query("DELETE FROM books WHERE id = :id")
    suspend fun remove(id: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun add(book: Book)

    @Query("UPDATE books SET openedAt = :time WHERE id = :id")
    suspend fun opened(id: String, time: Long)

    @Query("UPDATE books SET locator = :locator WHERE id = :id")
    suspend fun savePosition(id: String, locator: String)
}

@Database(entities = [Book::class], version = 1)
abstract class BooksDatabase : RoomDatabase() {
    abstract fun catalog(): Catalog
}
