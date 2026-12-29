package cn.beacon

import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

//ChatMessage 存展示文本；AgentHistory 存回放给模型的精简问答
@Entity(tableName = "Conversation")
data class Conversation(
    @PrimaryKey val id: String,
    val title: String,
    val created: Long,
    val updated: Long,
)

@Entity(tableName = "ChatMessage", indices = [Index("conversationId")])
data class ChatMessage(
    @PrimaryKey val id: String,
    val conversationId: String,
    val role: String,
    val text: String,
    val time: Long,
    val fileId: String? = null,
    val fileName: String? = null,
    val note: String = "",
)

@Entity(tableName = "ImportedFile")
data class ImportedFile(
    @PrimaryKey val id: String,
    val conversationId: String,
    val name: String,
    val text: String,
    val created: Long,
    val workspacePath: String = "",
)

@Entity(tableName = "AgentHistory", primaryKeys = ["conversationId", "position"])
data class AgentHistoryRow(
    val conversationId: String,
    val position: Int,
    val role: String,
    val text: String,
)

@Dao
abstract class ChatDao {
    @Query("SELECT * FROM Conversation ORDER BY updated DESC") abstract fun conversations(): Flow<List<Conversation>>
    @Query("SELECT * FROM Conversation WHERE id = :id") abstract suspend fun conversation(id: String): Conversation?
    @Query("SELECT * FROM ChatMessage WHERE conversationId = :id ORDER BY time, id")
    abstract fun messages(id: String): Flow<List<ChatMessage>>
    @Query("SELECT * FROM ChatMessage WHERE conversationId = :id ORDER BY time, id")
    abstract suspend fun snapshot(id: String): List<ChatMessage>
    @Query("SELECT * FROM ImportedFile WHERE id = :id") abstract suspend fun file(id: String): ImportedFile?
    @Query("SELECT * FROM ImportedFile WHERE conversationId = :id ORDER BY created")
    abstract suspend fun files(id: String): List<ImportedFile>
    @Upsert abstract suspend fun putConversation(row: Conversation)
    @Upsert abstract suspend fun putMessage(row: ChatMessage)
    @Upsert abstract suspend fun putFile(row: ImportedFile)
    @Query("UPDATE Conversation SET title = :title, updated = :time WHERE id = :id")
    abstract suspend fun rename(id: String, title: String, time: Long)
    @Query("UPDATE Conversation SET updated = :time WHERE id = :id")
    abstract suspend fun touch(id: String, time: Long)
    @Query("DELETE FROM Conversation WHERE id = :id") abstract suspend fun dropConversation(id: String)
    @Query("DELETE FROM ChatMessage WHERE conversationId = :id") abstract suspend fun clearMessages(id: String)
    @Query("DELETE FROM ImportedFile WHERE conversationId = :id") abstract suspend fun clearFiles(id: String)

    @Query("SELECT * FROM AgentHistory WHERE conversationId = :id ORDER BY position")
    abstract suspend fun history(id: String): List<AgentHistoryRow>
    @Query("DELETE FROM AgentHistory WHERE conversationId = :id") abstract suspend fun clearHistory(id: String)
    @Query("SELECT COALESCE(MAX(position), -1) + 1 FROM AgentHistory WHERE conversationId = :id")
    abstract suspend fun nextHistoryPosition(id: String): Int
    @Insert abstract suspend fun insertHistory(rows: List<AgentHistoryRow>)

    //追加一轮问答，供重启回放
    @Transaction
    open suspend fun appendHistory(id: String, user: String, assistant: String) {
        var position = nextHistoryPosition(id)
        insertHistory(
            listOf(
                AgentHistoryRow(id, position++, "user", user),
                AgentHistoryRow(id, position, "assistant", assistant),
            )
        )
    }

    @Transaction
    open suspend fun saveHistory(id: String, rows: List<AgentHistoryRow>) {
        clearHistory(id)
        insertHistory(rows)
    }

    @Transaction
    open suspend fun deleteConversation(id: String) {
        clearMessages(id)
        clearFiles(id)
        clearHistory(id)
        dropConversation(id)
    }
}

internal val CHAT_MIGRATION = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS Conversation (
            id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL,
            created INTEGER NOT NULL, updated INTEGER NOT NULL)""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS ChatMessage (
            id TEXT NOT NULL PRIMARY KEY, conversationId TEXT NOT NULL, role TEXT NOT NULL,
            text TEXT NOT NULL, time INTEGER NOT NULL, fileId TEXT, fileName TEXT,
            note TEXT NOT NULL)""")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_ChatMessage_conversationId ON ChatMessage(conversationId)")
        db.execSQL("""CREATE TABLE IF NOT EXISTS ImportedFile (
            id TEXT NOT NULL PRIMARY KEY, conversationId TEXT NOT NULL, name TEXT NOT NULL,
            text TEXT NOT NULL, created INTEGER NOT NULL)""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS AgentHistory (
            conversationId TEXT NOT NULL, position INTEGER NOT NULL, role TEXT NOT NULL,
            text TEXT NOT NULL, PRIMARY KEY(conversationId, position))""")
    }
}

internal val WORKSPACE_MIGRATION = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE ImportedFile ADD COLUMN workspacePath TEXT NOT NULL DEFAULT ''")
    }
}
