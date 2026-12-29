package com.app.assistant.db

import android.content.Context
import com.app.assistant.model.Conversation
import com.app.assistant.model.Group
import com.app.assistant.model.Attachment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Pure-Kotlin helper matching encrypted conversation titles and in-memory decrypted bodies.
 * Never persists plaintext search indexes to disk.
 */
object ConversationSearchMatcher {
    fun matches(query: String, title: String, messageBodies: List<String>): Boolean {
        val needle = query.trim()
        if (needle.isEmpty()) return true
        if (title.contains(needle, ignoreCase = true)) return true
        return messageBodies.any { it.contains(needle, ignoreCase = true) }
    }
}

class DynamicConversationRepository(
    context: Context,
) {
    private val db = AppDatabase.getDatabase(context)
    private val dao = db.conversationDao()
    var currentGroupId: Long = -1L
    private val writeMutex = Mutex()

    private suspend fun startNewChat(msg: String): Long {
        return withContext(Dispatchers.IO) {
            val plainTitle = generateChatTitle(msg)
            val (encryptedTitle, titleIv) = EncryptionUtil.encrypt(plainTitle)
            val group = GroupEntity(
                title = encryptedTitle,
                titleIv = titleIv,
                createdAt = System.nanoTime()
            )
            currentGroupId = dao.insertGroup(group)
            currentGroupId
        }
    }

    private fun generateChatTitle(msg: String): String {
        val date = Date()
        val words = msg.split(" ").take(2).joinToString(" ")
        val time = SimpleDateFormat("h:mm aa - EEE, MMM d", Locale.getDefault()).format(date)
        return "$words $time"
    }

    suspend fun addMessage(conversation: Conversation) {
        writeMutex.withLock {
            withContext(Dispatchers.IO) {
                if (currentGroupId == -1L) {
                    currentGroupId = startNewChat(conversation.text)
                }

                val (encryptedText, iv) = EncryptionUtil.encrypt(conversation.text)

                val messageEntity = MessageEntity(
                    id = conversation.id,
                    text = encryptedText,
                    isMe = conversation.isMe,
                    category = conversation.category,
                    contentURL = conversation.contentURL,
                    navigationURI = conversation.navigationURI,
                    iv = iv,
                    groupId = currentGroupId
                )
                dao.insertMessage(messageEntity)

                // Insert attachments
                conversation.attachments.forEach { attachment ->
                    val attachmentEntity = AttachmentEntity(
                        id = attachment.id,
                        messageId = conversation.id,
                        filePath = attachment.filePath,
                        mimeType = attachment.mimeType,
                        fileName = attachment.fileName,
                        iv = attachment.iv
                    )
                    dao.insertAttachment(attachmentEntity)
                }
            }
        }
    }

    suspend fun deleteMessage(id: Long) {
        writeMutex.withLock {
            withContext(Dispatchers.IO) {
                val attachmentEntities = dao.getAttachmentsForMessage(id)
                attachmentEntities.forEach { att ->
                    try {
                        val file = java.io.File(att.filePath)
                        if (file.exists()) {
                            file.delete()
                        }
                    } catch (e: Exception) {
                        com.app.assistant.common.RedactingLogger.e("DynamicConversationRepository", "Unexpected error", e)
                    }
                }
                dao.deleteAttachmentsForMessage(id)
                dao.deleteMessageById(id)
            }
        }
    }

    suspend fun updateMessage(
        oldConversation: Conversation,
        newConversation: Conversation,
    ) {
        writeMutex.withLock {
            withContext(Dispatchers.IO) {
                val (encryptedText, iv) = EncryptionUtil.encrypt(newConversation.text)

                val messageEntity = MessageEntity(
                    id = newConversation.id,
                    text = encryptedText,
                    isMe = newConversation.isMe,
                    category = newConversation.category,
                    contentURL = newConversation.contentURL,
                    navigationURI = newConversation.navigationURI,
                    iv = iv,
                    groupId = currentGroupId
                )
                dao.updateMessage(messageEntity)

                // Delete old attachments first and insert new ones
                dao.deleteAttachmentsForMessage(newConversation.id)
                newConversation.attachments.forEach { attachment ->
                    val attachmentEntity = AttachmentEntity(
                        id = attachment.id,
                        messageId = newConversation.id,
                        filePath = attachment.filePath,
                        mimeType = attachment.mimeType,
                        fileName = attachment.fileName,
                        iv = attachment.iv
                    )
                    dao.insertAttachment(attachmentEntity)
                }
            }
        }
    }

    suspend fun clearMessages(conversations: List<Conversation>) {
        writeMutex.withLock {
            withContext(Dispatchers.IO) {
                conversations.forEach { conversation ->
                    val attachmentEntities = dao.getAttachmentsForMessage(conversation.id)
                    attachmentEntities.forEach { att ->
                        try {
                            val file = java.io.File(att.filePath)
                            if (file.exists()) {
                                file.delete()
                            }
                        } catch (e: Exception) {
                            com.app.assistant.common.RedactingLogger.e("DynamicConversationRepository", "Unexpected error", e)
                        }
                    }
                    dao.deleteAttachmentsForMessage(conversation.id)
                }
                val ids = conversations.map { it.id }
                dao.deleteMessagesByIds(ids)
                dao.deleteGroupById(currentGroupId)
                currentGroupId = -1L
            }
        }
    }

    suspend fun deleteGroup(groupId: Long) {
        writeMutex.withLock {
            withContext(Dispatchers.IO) {
                val filePaths = dao.getAttachmentFilePathsForGroup(groupId)
                filePaths.forEach { filePath ->
                    try {
                        val file = java.io.File(filePath)
                        if (file.exists()) {
                            file.delete()
                        }
                    } catch (e: Exception) {
                        com.app.assistant.common.RedactingLogger.e("DynamicConversationRepository", "Unexpected error", e)
                    }
                }
                dao.deleteAttachmentsForGroup(groupId)
                dao.deleteMessagesForGroup(groupId)
                dao.deleteGroupById(groupId)
            }
        }
    }

    /**
     * Searches decrypted group titles and decrypted message bodies strictly in memory.
     * Returns matching `groupId`s only; plaintext is never cached or persisted to disk.
     */
    suspend fun searchGroupIdsByQuery(query: String): Set<Long> = withContext(Dispatchers.IO) {
        val needle = query.trim()
        if (needle.isEmpty()) return@withContext emptySet()
        val matches = mutableSetOf<Long>()
        val groups = dao.getAllGroups()
        for (entity in groups) {
            val title = try {
                if (entity.titleIv.isNotEmpty()) {
                    EncryptionUtil.decrypt(entity.title, entity.titleIv)
                } else {
                    entity.title
                }
            } catch (_: Exception) {
                ""
            }
            if (title.contains(needle, ignoreCase = true)) {
                matches.add(entity.groupId)
                continue
            }
            val bodies = dao.getMessagesForGroup(entity.groupId).mapNotNull { msg ->
                try {
                    EncryptionUtil.decrypt(msg.text, msg.iv)
                } catch (_: Exception) {
                    null
                }
            }
            if (ConversationSearchMatcher.matches(needle, title, bodies)) {
                matches.add(entity.groupId)
            }
        }
        matches
    }

    suspend fun loadAllGroups(): MutableList<Group> {
        return withContext(Dispatchers.IO) {
            dao.getAllGroups().map { entity ->
                val title = if (entity.titleIv.isNotEmpty()) {
                    EncryptionUtil.decrypt(entity.title, entity.titleIv)
                } else {
                    // Legacy pre-v6 row stored in plaintext
                    entity.title
                }
                Group(groupId = entity.groupId, title = title)
            }.toMutableList()
        }
    }

    suspend fun loadMessagesForGroup(groupId: Long): MutableList<Conversation> {
        return withContext(Dispatchers.IO) {
            dao.getMessagesForGroup(groupId).map { entity ->
                val decryptedText = EncryptionUtil.decrypt(entity.text, entity.iv)
                val attachmentEntities = dao.getAttachmentsForMessage(entity.id)
                val attachments = attachmentEntities.map { attEntity ->
                    Attachment(
                        id = attEntity.id,
                        filePath = attEntity.filePath,
                        mimeType = attEntity.mimeType,
                        fileName = attEntity.fileName,
                        iv = attEntity.iv
                    )
                }

                Conversation(
                    id = entity.id,
                    text = decryptedText,
                    isMe = entity.isMe,
                    isLoading = false,
                    category = entity.category,
                    contentURL = entity.contentURL,
                    navigationURI = entity.navigationURI,
                    attachments = attachments
                )
            }.toMutableList()
        }
    }
}
