package com.abrah.nightmare;

import java.io.IOException;

/** Shared document verification. All reads and snapshots must use the same open handle. */
final class StudioFileCheck {
    private StudioFileCheck() {}

    static final class Stamp {
        final long device, inode, size, modified, changed;

        Stamp(long device, long inode, long size, long modified, long changed) {
            this.device=device;
            this.inode=inode;
            this.size=size;
            this.modified=modified;
            this.changed=changed;
        }

        // Keep the original registry format. Session and restart checks use all five fields.
        String key() {
            return device+":"+inode+":"+size+":"+modified+":"+changed;
        }
    }

    interface Reader { byte[] digest(boolean retry) throws Exception; }
    interface Snapshot { Stamp get() throws Exception; }

    // Only fixed messages and known pack labels are used for setup diagnostics.
    static final class Failure extends IOException {
        Failure(String reason) { super(reason); }
    }

    static Stamp verify(String label, long length, String expected, Stamp start,
                        Reader reader, Snapshot snapshot) throws Exception {
        Stamp before=start;
        for (int attempt=0; attempt<2; attempt++) {
            if (before.size!=length) throw wrongSize(label,length,before.size);
            byte[] digest=reader.digest(attempt!=0);
            Stamp after=snapshot.get();
            if (after.size!=length) throw wrongSize(label,length,after.size);
            if (after.device!=before.device || after.inode!=before.inode) {
                throw new Failure("The storage provider switched files while opening "+label+
                    ". Wait for the transfer to finish and select the local folder again.");
            }
            if (digest==null || digest.length!=32) throw new Failure("No valid checksum returned for "+label+". Retry setup.");
            StringBuilder hex=new StringBuilder(64);
            for (byte b:digest) {
                hex.append(Character.forDigit((b >>> 4) & 15,16));
                hex.append(Character.forDigit(b & 15,16));
            }
            boolean matches=hex.toString().equalsIgnoreCase(expected);
            // A read can coincide with a provider metadata refresh. If modification
            // time moved, or an unstable snapshot failed the hash, reread from zero.
            // A ctime-only refresh with the exact expected bytes needs no second scan.
            if (attempt==0 && (before.modified!=after.modified ||
                    (!matches && before.changed!=after.changed))) {
                before=after;
                continue;
            }
            if (before.modified!=after.modified) {
                throw new Failure(label+" is still being updated. Finish copying or syncing, then retry from local storage.");
            }
            if (!matches) {
                throw new Failure("Checksum mismatch for "+label+". Check the source and recopy only this file, then retry.");
            }
            return after;
        }
        throw new AssertionError("Verification did not finish");
    }

    private static Failure wrongSize(String label,long expected,long actual) {
        return new Failure("Wrong size for "+label+". Expected "+expected+" bytes, found "+actual+
            ". Finish the transfer or select the original file.");
    }
}
