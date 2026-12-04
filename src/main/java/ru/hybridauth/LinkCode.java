package ru.hybridauth;

/** Numeric message for mobile entry, with legacy bot commands accepted for compatibility. */
final class LinkCode {
  static String parse(String text){
    if(text==null)return null;String value=text.strip();
    for(String prefix:new String[]{"/start ","!link "})if(value.startsWith(prefix)){value=value.substring(prefix.length()).strip();break;}
    return value.matches("[0-9]{6}")?value:null;
  }
}
