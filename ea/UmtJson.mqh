//+------------------------------------------------------------------+
//| UmtJson.mqh - minimal JSON builder/parser for the Universal MT5 EA|
//| MQL5 ships no JSON library; this covers the backend protocol only. |
//+------------------------------------------------------------------+
#property copyright "Universal MT5"
#property version   "1.00"

// ---------------------------------------------------------------- builder
class CJsonBuilder
{
private:
   string m_buf;
public:
   CJsonBuilder() { m_buf = ""; }

   void BeginObject() { AddComma(); m_buf += "{"; Reset(); }
   void EndObject()   { m_buf += "}"; Set(); }
   void BeginArray()  { AddComma(); m_buf += "["; Reset(); }
   void EndArray()    { m_buf += "]"; Set(); }

   void AddString(const string key, const string value)
   {
      AddComma();
      m_buf += "\"" + key + "\":\"" + Escape(value) + "\"";
      Set();
   }

   void AddNumber(const string key, const double value, const int digits = 8)
   {
      AddComma();
      m_buf += "\"" + key + "\":" + FormatNumber(value, digits);
      Set();
   }

   void AddInt(const string key, const long value)
   {
      AddComma();
      m_buf += "\"" + key + "\":" + IntegerToString(value);
      Set();
   }

   void AddBool(const string key, const bool value)
   {
      AddComma();
      m_buf += "\"" + key + "\":" + (value ? "true" : "false");
      Set();
   }

   void AddRaw(const string key, const string raw)
   {
      AddComma();
      m_buf += "\"" + key + "\":" + raw;
      Set();
   }

   string ToString() const { return m_buf; }

private:
   bool   m_needsComma;
   int    m_depth;

   void Reset() { m_needsComma = false; }
   void Set()   { m_needsComma = true; }
   void AddComma() { if(m_needsComma) m_buf += ","; }

   static string Escape(const string value)
   {
      string out = value;
      StringReplace(out, "\\", "\\\\");
      StringReplace(out, "\"", "\\\"");
      StringReplace(out, "\n", "\\n");
      StringReplace(out, "\r", "\\r");
      StringReplace(out, "\t", "\\t");
      return out;
   }

   static string FormatNumber(const double value, const int digits)
   {
      string out = DoubleToString(value, digits);
      // strip trailing zeros but keep at least one decimal for clarity
      if(StringFind(out, ".") >= 0)
      {
         while(StringLen(out) > 1 && StringGetCharacter(out, StringLen(out) - 1) == '0')
            out = StringSubstr(out, 0, StringLen(out) - 1);
         if(StringLen(out) > 1 && StringGetCharacter(out, StringLen(out) - 1) == '.')
            out = StringSubstr(out, 0, StringLen(out) - 1);
      }
      return out;
   }
};

// ---------------------------------------------------------------- parser
// A compact recursive-descent parser producing value trees of strings.
// The backend protocol returns flat objects / arrays of objects / scalars.

enum ENUM_JSON_TYPE { JSON_NULL, JSON_BOOL, JSON_NUMBER, JSON_STRING, JSON_ARRAY, JSON_OBJECT };

class CJsonValue
{
public:
   ENUM_JSON_TYPE  type;
   string          s;       // string / number / bool ("true"/"false")
   string          keys[];  // object keys
   CJsonValue     *values[];// object values / array items

   CJsonValue() : type(JSON_NULL) {}
   ~CJsonValue() { Clear(); }

   void Clear()
   {
      int n = ArraySize(values);
      for(int i = 0; i < n; i++)
         if(CheckPointer(values[i]) == POINTER_DYNAMIC)
            delete values[i];
      ArrayResize(values, 0);
      ArrayResize(keys, 0);
   }

   bool IsObject() const { return type == JSON_OBJECT; }
   bool IsArray()  const { return type == JSON_ARRAY; }
   bool IsString() const { return type == JSON_STRING; }
   bool IsNumber() const { return type == JSON_NUMBER; }
   bool IsBool()   const { return type == JSON_BOOL; }

   string AsString(const string def = "") const { return (type == JSON_STRING || type == JSON_NUMBER || type == JSON_BOOL) ? s : def; }
   double AsDouble(const double def = 0.0) const { return (type == JSON_NUMBER || type == JSON_STRING) ? StringToDouble(s) : def; }
   long   AsLong(const long def = 0) const { return (type == JSON_NUMBER || type == JSON_STRING) ? (long)StringToDouble(s) : def; }
   bool   AsBool(const bool def = false) const { return type == JSON_BOOL ? (s == "true") : def; }

   int Size() const { return ArraySize(values); }

   CJsonValue *Get(const string key) const
   {
      int n = ArraySize(keys);
      for(int i = 0; i < n; i++)
         if(keys[i] == key)
            return values[i];
      return NULL;
   }

   string GetString(const string key, const string def = "") const { CJsonValue *v = Get(key); return v == NULL ? def : v.AsString(def); }
   double GetDouble(const string key, const double def = 0.0) const { CJsonValue *v = Get(key); return v == NULL ? def : v.AsDouble(def); }
   long   GetLong(const string key, const long def = 0) const { CJsonValue *v = Get(key); return v == NULL ? def : v.AsLong(def); }
   bool   GetBool(const string key, const bool def = false) const { CJsonValue *v = Get(key); return v == NULL ? def : v.AsBool(def); }
};

class CJsonParser
{
public:
   static bool Parse(const string text, CJsonValue &root)
   {
      int pos = 0;
      string t = text;
      return ParseValue(t, pos, root);
   }

private:
   static void SkipWhite(const string t, int &pos)
   {
      while(pos < StringLen(t))
      {
         ushort c = StringGetCharacter(t, pos);
         if(c == ' ' || c == '\t' || c == '\n' || c == '\r') pos++;
         else break;
      }
   }

   static bool ParseValue(const string t, int &pos, CJsonValue &out)
   {
      SkipWhite(t, pos);
      if(pos >= StringLen(t)) return false;
      ushort c = StringGetCharacter(t, pos);
      if(c == '{') return ParseObject(t, pos, out);
      if(c == '[') return ParseArray(t, pos, out);
      if(c == '"') { out.type = JSON_STRING; return ParseString(t, pos, out.s); }
      if(c == 't' || c == 'f') { out.type = JSON_BOOL; return ParseLiteral(t, pos, out.s); }
      if(c == 'n') { out.type = JSON_NULL; string dummy; return ParseLiteral(t, pos, dummy); }
      out.type = JSON_NUMBER;
      return ParseNumber(t, pos, out.s);
   }

   static bool ParseObject(const string t, int &pos, CJsonValue &out)
   {
      out.type = JSON_OBJECT;
      out.Clear();
      pos++; // {
      SkipWhite(t, pos);
      if(pos < StringLen(t) && StringGetCharacter(t, pos) == '}') { pos++; return true; }
      while(pos < StringLen(t))
      {
         SkipWhite(t, pos);
         string key = "";
         if(!ParseString(t, pos, key)) return false;
         SkipWhite(t, pos);
         if(pos >= StringLen(t) || StringGetCharacter(t, pos) != ':') return false;
         pos++;
         CJsonValue *val = new CJsonValue();
         if(val == NULL) return false;
         if(!ParseValue(t, pos, val))
         {
            delete val;
            return false;
         }
         int n = ArraySize(out.keys);
         ArrayResize(out.keys, n + 1);
         ArrayResize(out.values, n + 1);
         out.keys[n] = key;
         out.values[n] = val;
         SkipWhite(t, pos);
         if(pos < StringLen(t) && StringGetCharacter(t, pos) == ',') { pos++; continue; }
         if(pos < StringLen(t) && StringGetCharacter(t, pos) == '}') { pos++; return true; }
         return false;
      }
      return false;
   }

   static bool ParseArray(const string t, int &pos, CJsonValue &out)
   {
      out.type = JSON_ARRAY;
      out.Clear();
      pos++; // [
      SkipWhite(t, pos);
      if(pos < StringLen(t) && StringGetCharacter(t, pos) == ']') { pos++; return true; }
      while(pos < StringLen(t))
      {
         CJsonValue *val = new CJsonValue();
         if(val == NULL) return false;
         if(!ParseValue(t, pos, val))
         {
            delete val;
            return false;
         }
         int n = ArraySize(out.values);
         ArrayResize(out.values, n + 1);
         out.values[n] = val;
         SkipWhite(t, pos);
         if(pos < StringLen(t) && StringGetCharacter(t, pos) == ',') { pos++; continue; }
         if(pos < StringLen(t) && StringGetCharacter(t, pos) == ']') { pos++; return true; }
         return false;
      }
      return false;
   }

   static bool ParseString(const string t, int &pos, string &out)
   {
      if(pos >= StringLen(t) || StringGetCharacter(t, pos) != '"') return false;
      pos++;
      out = "";
      while(pos < StringLen(t))
      {
         ushort c = StringGetCharacter(t, pos);
         if(c == '"') { pos++; return true; }
         if(c == '\\')
         {
            pos++;
            if(pos >= StringLen(t)) return false;
            ushort e = StringGetCharacter(t, pos);
            if(e == '"') out += "\"";
            else if(e == '\\') out += "\\";
            else if(e == '/') out += "/";
            else if(e == 'n') out += "\n";
            else if(e == 'r') out += "\r";
            else if(e == 't') out += "\t";
            else if(e == 'u') { pos += 4; out += "?"; continue; }
            else return false;
            pos++;
            continue;
         }
         out += ShortToString(c);
         pos++;
      }
      return false;
   }

   static bool ParseLiteral(const string t, int &pos, string &out)
   {
      int start = pos;
      while(pos < StringLen(t))
      {
         ushort c = StringGetCharacter(t, pos);
         if(c < 'a' || c > 'z') break;
         pos++;
      }
      out = StringSubstr(t, start, pos - start);
      return StringLen(out) > 0;
   }

   static bool ParseNumber(const string t, int &pos, string &out)
   {
      int start = pos;
      while(pos < StringLen(t))
      {
         ushort c = StringGetCharacter(t, pos);
         if((c >= '0' && c <= '9') || c == '-' || c == '+' || c == '.' || c == 'e' || c == 'E') pos++;
         else break;
      }
      out = StringSubstr(t, start, pos - start);
      return StringLen(out) > 0;
   }
};
