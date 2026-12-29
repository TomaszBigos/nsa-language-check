package org.madatalk.nsa;

public interface Detector {
    void train(int targetCount, boolean quiet);
    NegativeSelectionAlgorithm.DetectionResult detect(String word);
    int detectorCount();
    String name();
}