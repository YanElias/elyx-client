import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

public class PatchElyx {
    public static void main(String[] args) throws Exception {
        File jar = new File(args[0]);
        File backup = new File(args[0] + ".bak");
        File temp = new File(args[0] + ".tmp");

        String target = "net/minecraftforge/gradle/tasks/DownloadAssetsTask$GetAssetTask.class";
        byte[] oldText = "http://resources.download.minecraft.net/".getBytes("UTF-8");
        byte[] newText = "https://resources.download.minecraft.net/".getBytes("UTF-8");

        Files.copy(jar.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING);

        boolean found = false;

        try (ZipFile source = new ZipFile(jar);
             ZipOutputStream output = new ZipOutputStream(new FileOutputStream(temp))) {

            Enumeration<? extends ZipEntry> entries = source.entries();
            Set<String> seen = new HashSet<String>();

            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (!seen.add(entry.getName())) continue;
                byte[] data;

                try (InputStream in = source.getInputStream(entry);
                     ByteArrayOutputStream buffer = new ByteArrayOutputStream()) {
                    byte[] block = new byte[8192];
                    int n;
                    while ((n = in.read(block)) != -1) buffer.write(block, 0, n);
                    data = buffer.toByteArray();
                }

                if (entry.getName().equals(target)) {
                    data = replaceConstant(data, oldText, newText);
                    found = true;
                }

                ZipEntry copy = new ZipEntry(entry.getName());
                copy.setTime(entry.getTime());
                output.putNextEntry(copy);
                output.write(data);
                output.closeEntry();
            }
        }

        if (!found) {
            temp.delete();
            throw new Exception("Endereço antigo não encontrado na classe.");
        }

        Files.move(temp.toPath(), jar.toPath(), StandardCopyOption.REPLACE_EXISTING);
        System.out.println("Correção aplicada! Backup salvo em: " + backup);
    }

    static byte[] replaceConstant(byte[] data, byte[] oldText, byte[] newText) throws Exception {
        int count = ((data[8] & 255) << 8) | (data[9] & 255);
        int pos = 10;

        for (int i = 1; i < count; i++) {
            int tag = data[pos++] & 255;

            if (tag == 1) {
                int size = ((data[pos] & 255) << 8) | (data[pos + 1] & 255);
                int start = pos + 2;

                if (size == oldText.length) {
                    boolean match = true;
                    for (int j = 0; j < size; j++)
                        if (data[start + j] != oldText[j]) match = false;

                    if (match) {
                        byte[] result = new byte[data.length + newText.length - oldText.length];
                        System.arraycopy(data, 0, result, 0, pos);
                        result[pos] = (byte)(newText.length >> 8);
                        result[pos + 1] = (byte)newText.length;
                        System.arraycopy(newText, 0, result, pos + 2, newText.length);
                        System.arraycopy(data, start + size, result, pos + 2 + newText.length,
                                data.length - start - size);
                        return result;
                    }
                }

                pos = start + size;
            } else if (tag == 3 || tag == 4 || tag == 9 || tag == 10 ||
                       tag == 11 || tag == 12 || tag == 17 || tag == 18) {
                pos += 4;
            } else if (tag == 5 || tag == 6) {
                pos += 8;
                i++;
            } else if (tag == 7 || tag == 8 || tag == 16 || tag == 19 || tag == 20) {
                pos += 2;
            } else if (tag == 15) {
                pos += 3;
            } else {
                throw new Exception("Tipo de constante desconhecido: " + tag);
            }
        }

        throw new Exception("Texto HTTP não encontrado.");
    }
}
