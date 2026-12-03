package com.elena.fileviewer;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;

/** Muat PDF dari memori supaya fail asal tidak dikunci (Windows tak boleh ganti fail yang sedang dibuka). */
public final class Pdf {
    private Pdf() {}

    public static PDDocument load(File f) throws IOException {
        try {
            return PDDocument.load(Files.readAllBytes(f.toPath()));
        } catch (InvalidPasswordException e) {
            throw new IOException("This PDF is password protected. Remove the password first.");
        }
    }

    public static PDDocument load(byte[] data, String password) throws IOException {
        return password == null ? PDDocument.load(data) : PDDocument.load(data, password);
    }
}
