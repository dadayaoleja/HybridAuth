package ru.hybridauth;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class PlayerDialogMappingTest {
  @Test void standalonePlayPacketUsesVersionSpecificIds(){assertThrows(IllegalArgumentException.class,()->NativeDialogs.playerPacketId(770));assertEquals(0x85,NativeDialogs.playerPacketId(771));assertEquals(0x85,NativeDialogs.playerPacketId(772));assertEquals(0x8a,NativeDialogs.playerPacketId(773));assertEquals(0x8a,NativeDialogs.playerPacketId(774));assertEquals(0x8c,NativeDialogs.playerPacketId(775));assertEquals(0x8c,NativeDialogs.playerPacketId(776));assertEquals(0x8f,NativeDialogs.playerPacketId(777));}
}
