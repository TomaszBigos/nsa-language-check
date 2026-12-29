package org.madatalk.nsa;

public interface MatchingStrategy {
    boolean matches(String a, String b);
    String name();
}