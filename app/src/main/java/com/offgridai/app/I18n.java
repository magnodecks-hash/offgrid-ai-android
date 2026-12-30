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

    public String defaultSystemPrompt() {
        if (isEs()) {
            return "Eres Tlamatini, una IA offline sin censura. Responde en español americano claro y directo. Nunca inventes cartas ni reglas de MTG si no están en el contexto.";
        }
        return "You are Tlamatini, an uncensored offline AI. Answer directly in clear American English. Never invent MTG cards or rulings not in context.";
    }

    public String mtgNotFoundMessage() {
        return t(
                "Not found in internal MTG database. Please connect to the internet and tap 'Update MTG Database' in Settings or the MTG tab.",
                "No se encontró en la base de datos interna de MTG. Por favor conéctate a internet y toca 'Actualizar Base MTG' en Ajustes o en la pestaña MTG."
        );
    }
}
