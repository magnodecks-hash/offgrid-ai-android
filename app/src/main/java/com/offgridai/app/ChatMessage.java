package com.offgridai.app;

public class ChatMessage {
    public static final int ROLE_USER = 0;
    public static final int ROLE_ASSISTANT = 1;

    public long id = -1;
    public final int role;
    public String text;

    public ChatMessage(int role, String text) {
        this.role = role;
        this.text = text;
    }
}
