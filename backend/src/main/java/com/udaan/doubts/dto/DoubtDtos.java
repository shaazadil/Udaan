package com.udaan.doubts.dto;

import java.util.List;

public class DoubtDtos {

    public static class AskDoubtRequest {
        private Long sessionId;
        private String targetRole;
        private String topic;
        private String question;

        public Long getSessionId() { return sessionId; }
        public void setSessionId(Long sessionId) { this.sessionId = sessionId; }
        public String getTargetRole() { return targetRole; }
        public void setTargetRole(String targetRole) { this.targetRole = targetRole; }
        public String getTopic() { return topic; }
        public void setTopic(String topic) { this.topic = topic; }
        public String getQuestion() { return question; }
        public void setQuestion(String question) { this.question = question; }
    }

    public static class DoubtMessageDto {
        private Long id;
        private String senderRole;
        private String content;
        private String topic;
        private String createdAt;

        public Long getId() { return id; }
        public void setId(Long id) { this.id = id; }
        public String getSenderRole() { return senderRole; }
        public void setSenderRole(String senderRole) { this.senderRole = senderRole; }
        public String getContent() { return content; }
        public void setContent(String content) { this.content = content; }
        public String getTopic() { return topic; }
        public void setTopic(String topic) { this.topic = topic; }
        public String getCreatedAt() { return createdAt; }
        public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }
    }

    public static class DoubtSessionDto {
        private Long id;
        private String title;
        private String targetRole;
        private String topic;
        private int messageCount;
        private String createdAt;
        private String updatedAt;
        private List<DoubtMessageDto> messages;

        public Long getId() { return id; }
        public void setId(Long id) { this.id = id; }
        public String getTitle() { return title; }
        public void setTitle(String title) { this.title = title; }
        public String getTargetRole() { return targetRole; }
        public void setTargetRole(String targetRole) { this.targetRole = targetRole; }
        public String getTopic() { return topic; }
        public void setTopic(String topic) { this.topic = topic; }
        public int getMessageCount() { return messageCount; }
        public void setMessageCount(int messageCount) { this.messageCount = messageCount; }
        public String getCreatedAt() { return createdAt; }
        public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }
        public String getUpdatedAt() { return updatedAt; }
        public void setUpdatedAt(String updatedAt) { this.updatedAt = updatedAt; }
        public List<DoubtMessageDto> getMessages() { return messages; }
        public void setMessages(List<DoubtMessageDto> messages) { this.messages = messages; }
    }

    public static class DoubtReplyResponse {
        private DoubtSessionDto session;
        private DoubtMessageDto userMessage;
        private DoubtMessageDto assistantMessage;

        public DoubtSessionDto getSession() { return session; }
        public void setSession(DoubtSessionDto session) { this.session = session; }
        public DoubtMessageDto getUserMessage() { return userMessage; }
        public void setUserMessage(DoubtMessageDto userMessage) { this.userMessage = userMessage; }
        public DoubtMessageDto getAssistantMessage() { return assistantMessage; }
        public void setAssistantMessage(DoubtMessageDto assistantMessage) { this.assistantMessage = assistantMessage; }
    }
}
