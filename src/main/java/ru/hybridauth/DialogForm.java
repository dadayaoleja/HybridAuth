package ru.hybridauth;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import com.google.gson.*;
import net.kyori.adventure.nbt.*;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

/** Vanilla inline dialog. Password inputs are sent as custom-action NBT, never as commands. */
final class DialogForm {
  record Submission(String password,String repeated) {}
  static boolean supports(int protocol){return protocol>=771&&protocol<=777;}
  static CompoundBinaryTag create(Config c,boolean register,String player,long seconds,String nonce,String notice) {
    var inputs=ListBinaryTag.builder(BinaryTagTypes.COMPOUND);
    inputs.add(input("password",c.message("dialog-password"),register?c.passwordMax:128,c.dialogWidth));
    if(register)inputs.add(input("repeat",c.message("dialog-repeat"),c.passwordMax,c.dialogWidth));
    String body=c.render(c.message(register?"dialog-register-body":"dialog-login-body"),player,seconds);
    if(!notice.isEmpty())body=notice+"\n"+body;
    var action=CompoundBinaryTag.builder().putString("type","minecraft:dynamic/custom").putString("id","hybridauth:auth")
        .put("additions",CompoundBinaryTag.builder().putString("nonce",nonce).putString("operation",register?"register":"login").build()).build();
    return CompoundBinaryTag.builder().putString("type","minecraft:notice")
        .put("title",text(c.render(c.message(register?"dialog-register-title":"dialog-login-title"),player,seconds)))
        .putBoolean("can_close_with_escape",false).putBoolean("pause",false).putString("after_action","wait_for_response")
        .put("body",CompoundBinaryTag.builder().putString("type","minecraft:plain_message").put("contents",text(body)).putInt("width",c.dialogWidth).build())
        .put("inputs",inputs.build()).put("action",CompoundBinaryTag.builder().put("label",text(c.message(register?"dialog-register-button":"dialog-login-button"))).putInt("width",c.dialogWidth).put("action",action).build()).build();
  }
  static CompoundBinaryTag createWaiting(Config c,String player,long seconds,String notice){
    return createWaiting(c,player,seconds,notice,"Telegram");
  }
  static CompoundBinaryTag createWaiting(Config c,String player,long seconds,String notice,String provider){
    String body=c.render(c.message("dialog-2fa-body"),player,seconds).replace("Telegram",provider);if(!notice.isEmpty())body=notice+"\n"+body;
    var action=CompoundBinaryTag.builder().putString("type","minecraft:dynamic/custom").putString("id","hybridauth:auth")
        .put("additions",CompoundBinaryTag.builder().putString("operation","waiting").build()).build();
    return CompoundBinaryTag.builder().putString("type","minecraft:notice")
        .put("title",text(c.render(c.message("dialog-2fa-title"),player,seconds).replace("Telegram",provider)))
        .putBoolean("can_close_with_escape",false).putBoolean("pause",false).putString("after_action","wait_for_response")
        .put("body",CompoundBinaryTag.builder().putString("type","minecraft:plain_message").put("contents",text(body)).putInt("width",c.dialogWidth).build())
        .put("action",CompoundBinaryTag.builder().put("label",text(c.message("dialog-2fa-button"))).putInt("width",c.dialogWidth).put("action",action).build()).build();
  }
  private static CompoundBinaryTag input(String key,String label,int max,int width){return CompoundBinaryTag.builder().putString("type","minecraft:text").putString("key",key).put("label",text(label)).putInt("max_length",max).putInt("width",width).build();}
  static CompoundBinaryTag createLink(Config c,String provider,String code,String url){
    String body=c.message("link-code-dialog-body").replace("%provider%",provider).replace("%code%",code);
    var buttons=ListBinaryTag.builder(BinaryTagTypes.COMPOUND)
        .add(linkButton(c.message("link-code-dialog-copy"),CompoundBinaryTag.builder().putString("type","copy_to_clipboard").putString("value",code).build(),c.dialogWidth))
        .add(linkButton(c.message("link-code-dialog-open"),CompoundBinaryTag.builder().putString("type","open_url").putString("url",url).build(),c.dialogWidth)).build();
    return CompoundBinaryTag.builder().putString("type","minecraft:multi_action")
        .put("title",text(c.message("link-code-dialog-title").replace("%provider%",provider)))
        .putBoolean("can_close_with_escape",true).putBoolean("pause",false).putString("after_action","none")
        .put("body",CompoundBinaryTag.builder().putString("type","minecraft:plain_message").put("contents",text(body)).putInt("width",c.dialogWidth).build())
        .put("actions",buttons).putInt("columns",1)
        .put("exit_action",CompoundBinaryTag.builder().put("label",text(c.message("link-code-dialog-close"))).putInt("width",c.dialogWidth).build()).build();
  }
  static CompoundBinaryTag createLinkConfirmation(Config c,String provider,String user,String command,String nonce){
    String body=c.message("link-code-dialog-confirm-body").replace("%provider%",provider).replace("%user%",user);
    // A notice uses its primary button as the close/Escape action. A separate
    // multi-action exit button must have no action, so Escape cannot confirm.
    return CompoundBinaryTag.builder().putString("type","minecraft:multi_action")
        .put("title",text(c.message("link-code-dialog-confirm-title")))
        .putBoolean("can_close_with_escape",true).putBoolean("pause",false).putString("after_action","close")
        .put("body",CompoundBinaryTag.builder().putString("type","minecraft:plain_message").put("contents",text(body)).putInt("width",c.dialogWidth).build())
        .put("actions",ListBinaryTag.builder(BinaryTagTypes.COMPOUND).add(linkButton(c.message("link-code-confirm-button"),CompoundBinaryTag.builder().putString("type","run_command").putString("command","/"+command+" confirm "+nonce).build(),c.dialogWidth)).build()).putInt("columns",1)
        .put("exit_action",CompoundBinaryTag.builder().put("label",text(c.message("link-code-dialog-cancel"))).putInt("width",c.dialogWidth).build()).build();
  }
  static CompoundBinaryTag createCommandConfirmation(Config c,String body,String command){
    var cancel=CompoundBinaryTag.builder().put("label",text(c.message("link-code-dialog-cancel"))).putInt("width",c.dialogWidth).build();
    return CompoundBinaryTag.builder().putString("type","minecraft:multi_action").put("title",text(c.message("menu-title")))
        .putBoolean("can_close_with_escape",true).putBoolean("pause",false).putString("after_action","close")
        .put("body",CompoundBinaryTag.builder().putString("type","minecraft:plain_message").put("contents",text(body)).putInt("width",c.dialogWidth).build())
        .put("actions",ListBinaryTag.builder(BinaryTagTypes.COMPOUND).add(linkButton(c.message("delete-button"),CompoundBinaryTag.builder().putString("type","run_command").putString("command",command).build(),c.dialogWidth)).build())
        .putInt("columns",1).put("exit_action",cancel).build();
  }
  private static CompoundBinaryTag linkButton(String label,CompoundBinaryTag action,int width){return CompoundBinaryTag.builder().put("label",text(label)).put("action",action).putInt("width",width).build();}
  static CompoundBinaryTag createMessage(Config c,net.kyori.adventure.text.Component message){
    var close=CompoundBinaryTag.builder().put("label",text(c.message("menu-close"))).putInt("width",c.dialogWidth).build();
    return CompoundBinaryTag.builder().putString("type","minecraft:multi_action")
        .put("title",text(c.message("menu-title"))).putBoolean("can_close_with_escape",true).putBoolean("pause",false).putString("after_action","close")
        .put("body",CompoundBinaryTag.builder().putString("type","minecraft:plain_message").put("contents",toTag(JsonParser.parseString(GsonComponentSerializer.gson().serialize(message)))).putInt("width",c.dialogWidth).build())
        .put("actions",ListBinaryTag.builder(BinaryTagTypes.COMPOUND).add(close).build()).putInt("columns",1).put("exit_action",close).build();
  }
  private static BinaryTag text(String value){
    String json=GsonComponentSerializer.gson().serialize(LegacyComponentSerializer.legacyAmpersand().deserialize(value));
    return toTag(JsonParser.parseString(json));
  }
  private static BinaryTag toTag(JsonElement json){
    if(json.isJsonObject()){var b=CompoundBinaryTag.builder();json.getAsJsonObject().entrySet().forEach(e->b.put(e.getKey(),toTag(e.getValue())));return b.build();}
    // Adventure's compact JSON mixes literal strings and component objects in `extra`.
    // NBT lists must be homogeneous, so wrap literal text as a component compound.
    if(json.isJsonArray()){var list=ListBinaryTag.builder();for(var e:json.getAsJsonArray()){BinaryTag tag=toTag(e);list.add(tag instanceof StringBinaryTag s?CompoundBinaryTag.builder().putString("text",s.value()).build():tag);}return list.build();}
    var p=json.getAsJsonPrimitive();if(p.isBoolean())return ByteBinaryTag.byteBinaryTag((byte)(p.getAsBoolean()?1:0));
    if(p.isNumber())return IntBinaryTag.intBinaryTag(p.getAsInt());return StringBinaryTag.stringBinaryTag(p.getAsString());
  }
  static Submission readSubmission(byte[] bytes,String nonce,boolean register) throws IOException {
    return readSubmission(bytes,nonce,register?"register":"login");
  }
  static Submission readSubmission(byte[] bytes,String nonce,String operation) throws IOException {
    boolean register=operation.equals("register");
    if(bytes.length>4096||nonce==null)throw new IOException("Invalid dialog payload");
    var in=new DataInputStream(new ByteArrayInputStream(bytes));int length=readVarInt(in);
    if(length<1||length>64)throw new IOException("Invalid action id");
    byte[] id=in.readNBytes(length);if(id.length!=length||!new String(id,StandardCharsets.UTF_8).equals("hybridauth:auth"))throw new IOException("Unexpected action");
    // Modern clients send VarInt(byteLength) + nullable NBT. Older variants use
    // direct nullable NBT (or Optional's boolean + NBT). A boolean is NOT a length:
    // it accidentally worked only while a modern payload length fit in one byte.
    in.mark(5);int framedLength=readVarInt(in);
    if(framedLength!=in.available()){
      in.reset();in.mark(2);int first=in.readUnsignedByte();
      if(first==10)in.reset();
      else if(first!=1)throw new IOException("Missing or invalid dialog fields");
    }
    var tag=BinaryTagIO.reader(4096).readNameless((DataInput)in);
    if(in.available()!=0||!nonce.equals(string(tag,"nonce"))||!operation.equals(string(tag,"operation")))throw new IOException("Stale or wrong dialog");
    String password=string(tag,"password"),repeat=register?string(tag,"repeat"):"";
    if(password.length()>128||repeat.length()>128)throw new IOException("Input too long");
    return new Submission(password,repeat);
  }
  private static String string(CompoundBinaryTag tag,String key) throws IOException {if(!(tag.get(key) instanceof StringBinaryTag s))throw new IOException("Invalid field type");return s.value();}
  private static int readVarInt(DataInputStream in) throws IOException {int result=0;for(int i=0;i<5;i++){int b=in.readUnsignedByte();result|=(b&127)<<(i*7);if((b&128)==0)return result;}throw new IOException("VarInt too long");}
}
