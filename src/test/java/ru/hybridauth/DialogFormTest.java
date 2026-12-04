package ru.hybridauth;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.io.*;
import java.nio.charset.StandardCharsets;
import net.kyori.adventure.nbt.*;
import static org.junit.jupiter.api.Assertions.*;
class DialogFormTest {
  @TempDir Path dir;
  @Test void versionBoundaryIs1216(){assertFalse(DialogForm.supports(767));assertFalse(DialogForm.supports(770));assertTrue(DialogForm.supports(771));assertTrue(DialogForm.supports(775));assertTrue(DialogForm.supports(777));assertFalse(DialogForm.supports(778));}
  @Test void registrationHasTwoInputsAndNeverRunsPasswordCommand() throws Exception {
    var form=DialogForm.create(new Config(dir),true,"Steve",60,"nonce","");
    assertEquals(2,form.getList("inputs").size());assertEquals("minecraft:dynamic/custom",form.getCompound("action").getCompound("action").getString("type"));
    assertFalse(form.toString().contains("run_command"));assertFalse(form.toString().contains("initial:"));
    assertEquals("nonce",form.getCompound("action").getCompound("action").getCompound("additions").getString("nonce"));
  }
  @Test void customPayloadMustMatchNonceOperationAndStringTypes() throws Exception {
    var tag=CompoundBinaryTag.builder().putString("nonce","right").putString("operation","register").putString("password","password").putString("repeat","password").build();
    var result=DialogForm.readSubmission(payload(tag),"right",true);assertEquals("password",result.password());
    assertThrows(IOException.class,()->DialogForm.readSubmission(payload(tag),"wrong",true));
    assertThrows(IOException.class,()->DialogForm.readSubmission(payload(tag),"right",false));
    assertThrows(IOException.class,()->DialogForm.readSubmission(new byte[4097],"right",true));
  }
  @Test void configuredMixedColorsRemainValidNbt() throws Exception {
    java.nio.file.Files.writeString(dir.resolve("config.properties"),"message.dialog-register-body=plain &aGreen &cRed &rplain\n");
    assertDoesNotThrow(()->DialogForm.create(new Config(dir),true,"Steve",60,"nonce",""));
  }
  @Test void readsPacketEncodedByOfficialMinecraft263Codec() throws Exception {
    try(var in=getClass().getResourceAsStream("/official-custom-action-26.3.bin")){
      assertNotNull(in);var result=DialogForm.readSubmission(in.readAllBytes(),"12345678-1234-1234-1234-123456789012",true);
      assertEquals("LongPasswordForWireTest123",result.password());assertEquals("LongPasswordForWireTest123",result.repeated());
    }
  }
  @Test void readsUnframedAndLengthPrefixedReplies() throws Exception {
    var tag=CompoundBinaryTag.builder().putString("nonce","right").putString("operation","register").putString("password","password").putString("repeat","password").build();
    var nbt=new ByteArrayOutputStream();BinaryTagIO.writer().writeNameless(tag,(DataOutput)new DataOutputStream(nbt));
    byte[] id="hybridauth:auth".getBytes(StandardCharsets.UTF_8);
    var plain=new ByteArrayOutputStream();plain.write(id.length);plain.write(id);plain.write(nbt.toByteArray());
    assertEquals("password",DialogForm.readSubmission(plain.toByteArray(),"right",true).password());
    var framed=new ByteArrayOutputStream();framed.write(id.length);framed.write(id);framed.write(nbt.size());framed.write(nbt.toByteArray());
    assertEquals("password",DialogForm.readSubmission(framed.toByteArray(),"right",true).password());
    framed.write(0);assertThrows(IOException.class,()->DialogForm.readSubmission(framed.toByteArray(),"right",true));
  }
  private byte[] payload(CompoundBinaryTag tag) throws IOException {
    var out=new ByteArrayOutputStream();byte[] id="hybridauth:auth".getBytes(StandardCharsets.UTF_8);out.write(id.length);out.write(id);out.write(1);
    BinaryTagIO.writer().writeNameless(tag,(DataOutput)new DataOutputStream(out));return out.toByteArray();
  }
}
