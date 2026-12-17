package server;

import util.DBUtil;
import java.nio.file.*;

public class RetiredFacesTest {
    public static void main(String[] args) throws Exception {
        if (!System.getenv("EMPLOYEE_DB_URL").matches("jdbc:mysql://127[.]0[.]0[.]1:[0-9]+/auth_lockout_test"))
            throw new IllegalArgumentException();
        var dir=Files.createTempDirectory("fracs-retired-test");
        try (var db=new DBUtil()) {
            for (String name:new String[]{"gui01.face","gui01.jpg","demo01.face","gui01.txt"})
                Files.writeString(dir.resolve(name),"synthetic");
            if (RetiredFaces.purge(db,dir)!=2 || RetiredFaces.purge(db,dir)!=0
                    || !Files.exists(dir.resolve("demo01.face")) || !Files.exists(dir.resolve("gui01.txt")))
                throw new AssertionError("Incorrect purge");
            Files.createSymbolicLink(dir.resolve("gui01.face"),dir.resolve("demo01.face"));
            try {
                RetiredFaces.purge(db,dir);
                throw new AssertionError("Unsafe link");
            } catch (java.io.IOException expected) {
                if (!Files.exists(dir.resolve("demo01.face"))) throw new AssertionError();
            }
            System.out.println("PASS retired files, active preservation, idempotence and symlink rejection");
        } finally {
            try (var files=Files.newDirectoryStream(dir)) {
                for (var f:files) Files.delete(f);
            }
            Files.delete(dir);
        }
    }
}
