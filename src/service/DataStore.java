package service;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;

/** Saves and loads the whole park state to one file (used at Start and Exit). */
public final class DataStore {

    private DataStore() {
    }

    public static void save(ParkSystem park, String fileName) throws IOException {
        try (ObjectOutputStream out = new ObjectOutputStream(new FileOutputStream(fileName))) {
            out.writeObject(park);
        }
    }

    /** Loads saved data, or returns a fresh system if there is no usable save file. */
    public static ParkSystem load(String fileName) {
        File file = new File(fileName);
        if (!file.exists()) {
            return new ParkSystem();
        }
        try (ObjectInputStream in = new ObjectInputStream(new FileInputStream(file))) {
            return (ParkSystem) in.readObject();
        } catch (IOException | ClassNotFoundException e) {
            System.out.println("Could not read saved data (" + e.getMessage() + "). Starting with a fresh system.");
            return new ParkSystem();
        }
    }
}
