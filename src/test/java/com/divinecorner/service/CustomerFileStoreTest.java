package com.divinecorner.service;

import com.divinecorner.entity.PrintUploadFile;
import com.divinecorner.exception.BadRequestException;
import com.divinecorner.exception.NotFoundException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class CustomerFileStoreTest {

    @TempDir
    Path dir;

    private static String sha(byte[] b) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));
    }

    @Test
    void chunksInAnyOrderGiveBackTheExactFile() throws Exception {
        CustomerFileStore store = new CustomerFileStore(dir.toString());
        byte[] original = new byte[2_500_123];
        new Random(7).nextBytes(original);
        PrintUploadFile f = PrintUploadFile.builder().id(UUID.randomUUID()).sizeBytes((long) original.length).chunkSize(1_000_000).build();
        assertEquals(3, f.totalChunks());
        for (int i : new int[]{2, 0, 1}) {
            byte[] part = Arrays.copyOfRange(original, i * 1_000_000, i * 1_000_000 + f.chunkLength(i));
            store.writeChunk(f.getId(), i, f.chunkLength(i), sha(part), new ByteArrayInputStream(part));
        }
        assertEquals(List.of(0, 1, 2), store.receivedChunks(f.getId()));
        assertEquals(sha(original), store.assemble(f.getId(), 3, original.length));
        assertArrayEquals(original, Files.readAllBytes(store.path(f.getId())));
        store.delete(f.getId());
        assertFalse(Files.exists(store.path(f.getId())));
        assertTrue(store.receivedChunks(f.getId()).isEmpty());
    }

    @Test
    void shortLongOrDamagedChunksAreRefused() {
        CustomerFileStore store = new CustomerFileStore(dir.toString());
        UUID id = UUID.randomUUID();
        for (int len : new int[]{9, 11}) {
            assertThrows(BadRequestException.class, () -> store.writeChunk(id, 0, 10, null, new ByteArrayInputStream(new byte[len])));
        }
        assertThrows(BadRequestException.class, () -> store.writeChunk(id, 0, 10, sha(new byte[9]), new ByteArrayInputStream(new byte[10])));
        assertTrue(store.receivedChunks(id).isEmpty());
    }

    @Test
    void linksCannotBeChangedOrUsedAfterExpiry() {
        FileLinkSigner signer = new FileLinkSigner("secret");
        UUID id = UUID.randomUUID();
        String token = signer.sign(FileLinkSigner.Kind.VIEW, id);
        assertEquals(new FileLinkSigner.Link(FileLinkSigner.Kind.VIEW, id), signer.verify(token));
        assertThrows(NotFoundException.class, () -> signer.verify(token.replace(id.toString(), UUID.randomUUID().toString())));
        assertThrows(NotFoundException.class, () -> signer.verify("junk"));
        assertThrows(NotFoundException.class, () -> signer.verify(signer.sign(FileLinkSigner.Kind.VIEW, id, Instant.now().minusSeconds(5))));
    }

    @Test
    void namesAreMadeSafe() {
        assertEquals("passwd", PrintUploadService.cleanName("../../etc/passwd"));
        assertEquals("a.jpg", PrintUploadService.cleanName("C:\\x\\a.jpg"));
        assertEquals("virus.exe", PrintUploadService.cleanName("virus.exe. ."));
        assertEquals("फोटो 1.png", PrintUploadService.cleanName("फोटो 1.png"));
        assertNull(PrintUploadService.viewableType("logo.svg"));
        assertEquals("image/jpeg", PrintUploadService.viewableType("A.JPG"));
    }
}
