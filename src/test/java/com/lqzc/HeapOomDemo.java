package com.lqzc;

import java.util.ArrayList;
import java.util.List;

/**
 * Run this main class on its own with a small -Xmx to practice diagnosing heap OOM.
 */
public class HeapOomDemo {

    private static final List<byte[]> RETAINED = new ArrayList<>();
    private static byte[] emergencyBuffer = new byte[1024 * 1024];

    public static void main(String[] args) throws InterruptedException {
        int megabytes = 0;
        try {
            while (true) {
                RETAINED.add(new byte[1024 * 1024]);
                megabytes++;
                Thread.sleep(100);
            }
        } catch (OutOfMemoryError error) {
            // Leave enough room to print the original error after the heap dump is written.
            emergencyBuffer = null;
            System.err.println("Retained about " + megabytes + " MiB before OOM");
            throw error;
        }
    }
}
