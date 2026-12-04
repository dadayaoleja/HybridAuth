package ru.hybridauth;

import java.security.*;
import java.util.*;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

final class Passwords {
  private static final int ITERATIONS=600_000;
  private static final SecureRandom RANDOM=new SecureRandom();
  static boolean valid(String password) {
    return password!=null && password.length()>=8 && password.length()<=128
        && password.codePoints().noneMatch(c->Character.isWhitespace(c)||Character.isSpaceChar(c)||Character.isISOControl(c));
  }
  static String hash(String password) {
    if(!supported(password))throw new IllegalArgumentException("Invalid password length or characters");
    byte[] salt=new byte[16];RANDOM.nextBytes(salt);
    return "pbkdf2-sha256$"+ITERATIONS+"$"+Base64.getEncoder().encodeToString(salt)+"$"
        +Base64.getEncoder().encodeToString(derive(password,salt,ITERATIONS));
  }
  static boolean verify(String password,String encoded) {
    if(!supported(password)||encoded==null||encoded.length()>128)return false;
    try {
      String[] p=encoded.split("\\$",-1);
      if(p.length!=4||!p[0].equals("pbkdf2-sha256"))return false;
      int rounds=Integer.parseInt(p[1]); if(rounds!=ITERATIONS)return false;
      byte[] salt=Base64.getDecoder().decode(p[2]), expected=Base64.getDecoder().decode(p[3]);
      if(salt.length!=16||expected.length!=32)return false;
      return MessageDigest.isEqual(expected,derive(password,salt,rounds));
    }catch(IllegalArgumentException e){return false;}
  }
  static boolean supported(String password){return password!=null&&password.length()>=1&&password.length()<=128&&password.codePoints().noneMatch(c->Character.isWhitespace(c)||Character.isSpaceChar(c)||Character.isISOControl(c));}
  private static byte[] derive(String password,byte[] salt,int rounds) {
    char[] chars=password.toCharArray(); PBEKeySpec spec=new PBEKeySpec(chars,salt,rounds,256);
    try{return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();}
    catch(GeneralSecurityException e){throw new IllegalStateException("Password provider unavailable",e);}
    finally{spec.clearPassword();Arrays.fill(chars,'\0');}
  }
}
