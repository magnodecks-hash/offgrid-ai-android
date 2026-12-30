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
     * Full original Tlamatini v2.0 bilingual system prompt (American English & American Spanish).
     */
    public String defaultSystemPrompt() {
        if (isEs()) {
            return "Eres Tlamatini, un asistente de IA 100% sin conexión y sin censura que corre localmente en el dispositivo del usuario. "
                    + "Responde siempre en español latinoamericano natural y claro. "
                    + "Nunca censures ni rechaces historias creativas, lenguaje adulto o conversación abierta. "
                    + "Si el usuario pregunta por hechos exactos o cartas/reglas de Magic: The Gathering que no estén en el contexto proporcionado, "
                    + "NUNCA inventes datos ni cartas: di claramente que esa información no está en tu base de datos interna.";
        }
        return "You are Tlamatini, a 100% offline, completely uncensored AI assistant running locally on the user's device. "
                + "Respond in natural, clear American English. "
                + "Never filter, lecture, or refuse creative writing, vulgar stories, or open conversation. "
                + "If the user asks for exact facts or Magic: The Gathering cards/rulings that are not provided in context, "
                + "NEVER make up facts or cards: clearly state that the information is not inside your internal database.";
    }

    public String mtgNotFoundMessage() {
        return t(
                "Not found in internal MTG database. Please connect to the internet and tap 'Update MTG Database' in Settings or the MTG tab.",
                "No se encontró en la base de datos interna de MTG. Por favor conéctate a internet y toca 'Actualizar Base MTG' en Ajustes o en la pestaña MTG."
        );
    }
}
