import com.peerspace.contract.ContractRules;
import static com.peerspace.contract.Contracts.*;
import java.util.List;
import java.util.UUID;
import java.nio.charset.StandardCharsets;
public class PeerSpaceContractSmoke {
    static void check(boolean test, String description) { if(!test) throw new AssertionError(description); System.out.println("PASS " + description); }
    public static void main(String[] args) {
        check(ContractRules.previewImageAllowed(MAX_PREVIEW_SOURCE_BYTES,4000,4000), "preview exact limits");
        check(!ContractRules.previewImageAllowed(MAX_PREVIEW_SOURCE_BYTES+1,100,100) && !ContractRules.previewImageAllowed(1,8193,1) && !ContractRules.previewImageAllowed(1,4001,4000) && !ContractRules.previewImageAllowed(1,Integer.MAX_VALUE,Integer.MAX_VALUE) && !ContractRules.previewImageAllowed(0,1,1), "preview rejects oversize and invalid metadata");
        check(ContractRules.blockCount(0) == 0, "empty file block count");
        check(ContractRules.blockCount(BLOCK_BYTES + 1L) == 2 && ContractRules.blockSize(BLOCK_BYTES + 1L,1)==1, "last block boundary");
        var h=ContractRules.sha256("abc".getBytes(StandardCharsets.UTF_8));
        check(h.equals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"),"SHA-256 known vector");
        var entry=new Entry("a.txt",EntryKind.FILE,3,0,h,List.of(h));
        var m=new Manifest(UUID.fromString("00000000-0000-0000-0000-000000000020"),"root",true,"",List.of(entry));
        check(ContractRules.revision(m).equals("3b2d0d67975f3c3f79bc991acb0b39a370053629f1c906f1b5dea7346c18ca3f"),"wire fixture manifest revision");
        ContractRules.requireRelativePath("资料/Main.java");
        check(true,"valid Unicode relative path");
        for(String path:List.of("../x","/x","C:/x","a\\b","a//b","a/./b","NUL.txt","x. ")) {
            boolean rejected=false; try {ContractRules.requireRelativePath(path);} catch(IllegalArgumentException e){rejected=true;}
            check(rejected,"reject " + path);
        }
        check(ContractRules.terminal(TransferState.CONFLICT) && !ContractRules.terminal(TransferState.INTERRUPTED),"terminal state semantics");
    }
}
