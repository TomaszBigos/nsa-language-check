package org.madatalk.language;

/**
 * Code written for one language, as a step of its word pipeline. A provider is found by its {@link #name()} in the
 * {@code stages} key; it comes either from {@link LanguageClassifier#create(LanguageConfig, java.util.List)} or from
 * the class path ({@link java.util.ServiceLoader}: a jar with
 * {@code META-INF/services/org.madatalk.language.WordStageProvider}). The engine ({@code nsa-core}) and the
 * built-in steps stay as they are; a step only reads the language's data.
 *
 * <pre>{@code
 * public final class DoubledLetters implements WordStageProvider {
 *     public String name() { return "doubled-letters"; }
 *     public WordStage create(LanguageData data) {
 *         return w -> w.text().matches(".*(.)\\1\\1.*") ? w.plugin(Verdict.FOREIGN, name(), null) : null;
 *     }
 * }
 * }</pre>
 */
public interface WordStageProvider {

    /** The name used in {@code stages}: lowercase letters, digits and '-'. */
    String name();

    /** The step for one classifier; called once, when the classifier is created. */
    WordStage create(LanguageData data);
}
