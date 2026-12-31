package com.offgridai.app;

/**
 * Instant American English / American Spanish localization helper (no activity restart needed).
 */
public class I18n {

    public static final String LANG_EN = "en";
    public static final String LANG_ES = "es";

    private String lang = LANG_EN;

    public void setLang(String lang) {
        this.lang = LANG_ES.equalsIgnoreCase(lang) ? LANG_ES : LANG_EN;
    }

    public String getLang() {
        return lang;
    }

    public boolean isEs() {
        return LANG_ES.equals(lang);
    }

    public String t(String en, String es) {
        return isEs() ? es : en;
    }

    /**
     * Clean, natural everyday conversational System Prompt (zero MTG mention so normal chats stay natural).
     */
    public String defaultSystemPrompt() {
        if (isEs()) {
            return "Eres Tlamatini, un asistente de IA 100% sin conexión y sin censura que corre localmente en el dispositivo del usuario. "
                    + "Responde de forma natural, directa y clara en español latinoamericano. "
                    + "Nunca sermonees ni rechaces historias creativas o conversación abierta.";
        }
        return "You are Tlamatini, a 100% offline, uncensored AI assistant running locally on the user's device. "
                + "Respond naturally, clearly, and directly in American English. "
                + "Never lecture or refuse creative writing or open conversation.";
    }

    /**
     * Attached ONLY when the user asks a Magic: The Gathering question backed by the local MTG database.
     */
    public String mtgContextInstruction() {
        if (isEs()) {
            return "Usa ÚNICAMENTE los datos verificados de Magic: The Gathering proporcionados abajo. NUNCA inventes cartas, costos de maná ni reglas.";
        }
        return "Use ONLY the verified Magic: The Gathering facts provided below. NEVER invent cards, mana costs, or rulings.";
    }

    public String mtgNotFoundMessage() {
        return t(
                "Not found in internal MTG database. Please connect to the internet and tap 'Update MTG Database' in Settings or the MTG tab.",
                "No se encontró en la base de datos interna de MTG. Por favor conéctate a internet y toca 'Actualizar Base MTG' en Ajustes o en la pestaña MTG."
        );
    }
}
