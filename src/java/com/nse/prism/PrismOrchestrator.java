package com.nse.prism;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

public class PrismOrchestrator {
    public static void main(String[] args) throws Exception {
        System.out.println("PRISM orchestration layer started");
        Process process = new ProcessBuilder("src\\c\\risk_engine.exe").start();

        BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
        String line;
        while ((line = reader.readLine()) != null) {
            System.out.println("[C-RISK] " + line);
        }

        int exitCode = process.waitFor();
        System.out.println("Risk engine exited with code " + exitCode);
    }
}
