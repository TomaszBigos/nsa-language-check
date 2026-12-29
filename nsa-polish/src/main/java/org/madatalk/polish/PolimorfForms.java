package org.madatalk.polish;

import morfologik.fsa.ByteSequenceIterator;
import morfologik.fsa.FSA;
import morfologik.stemming.Dictionary;

import java.nio.charset.StandardCharsets;

/**
 * "Is this word a PoliMorf form?", answered as {@code !lookup(word).isEmpty()} without decoding base forms and tags.
 * The nodes nearest the root of the automaton are the widest (morfologik scans a node's arcs one by one), so the
 * node after the first two bytes comes from a table built at start; the rest walks the automaton as morfologik's
 * {@code FSATraversal.match} does. The word is a form when the whole byte sequence is a proper prefix of the
 * automaton's sequences and a separator arc after it leads to at least one base form.
 * <p>Only for a UTF-8 dictionary without input conversion pairs (the Polish one); otherwise {@link #of} returns null.
 */
final class PolimorfForms {

    private final FSA fsa;
    private final byte separator;
    private final char separatorChar;
    private final int root;
    /** {@code (b0 << 8) | b1} -> the node after the first two bytes, 0 = no such prefix (or a terminal arc on it). */
    private final int[] afterTwo;
    private final ThreadLocal<Scratch> scratch;

    private static final class Scratch {
        byte[] buf = new byte[64];
        final ByteSequenceIterator forms;

        Scratch(FSA fsa, int root) {
            forms = new ByteSequenceIterator(fsa, root);
        }
    }

    private PolimorfForms(Dictionary dictionary) {
        this.fsa = dictionary.fsa;
        this.separator = dictionary.metadata.getSeparator();
        this.separatorChar = dictionary.metadata.getSeparatorAsChar();
        this.root = fsa.getRootNode();
        this.afterTwo = new int[1 << 16];
        for (int b0 = 0; b0 < 256; b0++) {
            int a0 = fsa.getArc(root, (byte) b0);
            if (a0 == 0 || fsa.isArcTerminal(a0)) continue;
            int n1 = fsa.getEndNode(a0);
            for (int a1 = fsa.getFirstArc(n1); a1 != 0; a1 = fsa.getNextArc(a1)) {
                byte b1 = fsa.getArcLabel(a1);
                if (fsa.getArc(n1, b1) != a1) continue;          // getArc answers with the first arc of a label
                if (!fsa.isArcTerminal(a1)) afterTwo[(b0 << 8) | (b1 & 0xFF)] = fsa.getEndNode(a1);
            }
        }
        this.scratch = ThreadLocal.withInitial(() -> new Scratch(fsa, root));
    }

    /** The fast check for {@code dictionary}, or {@code null} when it is not UTF-8 or converts its input. */
    static PolimorfForms of(Dictionary dictionary) {
        var meta = dictionary.metadata;
        if (!meta.getInputConversionPairs().isEmpty() || !StandardCharsets.UTF_8.equals(meta.getEncoder().charset())
                || dictionary.fsa.getRootNode() == 0) {
            return null;
        }
        return new PolimorfForms(dictionary);
    }

    /** {@code !lookup(word).isEmpty()} for this dictionary. */
    boolean contains(String word) {
        var sc = scratch.get();
        int len = word.length();
        if (sc.buf.length < 3 * len) sc.buf = new byte[3 * len];
        byte[] buf = sc.buf;
        int n = 0;
        for (int i = 0; i < len; i++) {
            char c = word.charAt(i);
            if (c == separatorChar) return false;
            if (c < 0x80) {
                buf[n++] = (byte) c;
            } else if (c < 0x800) {
                buf[n++] = (byte) (0xC0 | (c >> 6));
                buf[n++] = (byte) (0x80 | (c & 0x3F));
            } else if (Character.isSurrogate(c)) {
                if (!Character.isHighSurrogate(c) || i + 1 == len || !Character.isLowSurrogate(word.charAt(i + 1))) {
                    return false;                                // malformed: the encoder reports it, lookup is empty
                }
                int cp = Character.toCodePoint(c, word.charAt(++i));
                buf[n++] = (byte) (0xF0 | (cp >> 18));
                buf[n++] = (byte) (0x80 | ((cp >> 12) & 0x3F));
                buf[n++] = (byte) (0x80 | ((cp >> 6) & 0x3F));
                buf[n++] = (byte) (0x80 | (cp & 0x3F));
            } else {
                buf[n++] = (byte) (0xE0 | (c >> 12));
                buf[n++] = (byte) (0x80 | ((c >> 6) & 0x3F));
                buf[n++] = (byte) (0x80 | (c & 0x3F));
            }
        }
        int node = root, i = 0;
        if (n >= 3) {                                            // bytes 0 and 1 are not the last one
            node = afterTwo[((buf[0] & 0xFF) << 8) | (buf[1] & 0xFF)];
            if (node == 0) return false;
            i = 2;
        }
        for (; i < n; i++) {
            int arc = fsa.getArc(node, buf[i]);
            if (arc == 0) return false;
            if (i + 1 == n && fsa.isArcFinal(arc)) return false;   // EXACT_MATCH
            if (fsa.isArcTerminal(arc)) return false;               // AUTOMATON_HAS_PREFIX
            node = fsa.getEndNode(arc);
        }
        int arc = fsa.getArc(node, separator);
        if (arc == 0 || fsa.isArcFinal(arc)) return false;
        return sc.forms.restartFrom(fsa.getEndNode(arc)).hasNext();
    }
}
