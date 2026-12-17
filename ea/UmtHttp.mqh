//+------------------------------------------------------------------+
//| UmtHttp.mqh - HTTP transport for the Universal MT5 backend        |
//| Uses WebRequest (terminal must allow the backend URL).             |
//+------------------------------------------------------------------+
#property copyright "Universal MT5"

#include <Trade/Trade.mqh>
#include "UmtJson.mqh"

class CUmtHttp
{
private:
   string m_baseUrl;   // https://host[:port]
   string m_token;     // bearer token
   int    m_timeoutMs;

public:
   void Init(const string baseUrl, const int timeoutMs = 10000)
   {
      m_baseUrl = baseUrl;
      while(StringLen(m_baseUrl) > 0 && StringGetCharacter(m_baseUrl, StringLen(m_baseUrl) - 1) == '/')
         m_baseUrl = StringSubstr(m_baseUrl, 0, StringLen(m_baseUrl) - 1);
      m_timeoutMs = timeoutMs;
      m_token = "";
   }

   void SetToken(const string token) { m_token = token; }
   string Token() const { return m_token; }
   bool HasToken() const { return StringLen(m_token) > 0; }

   // Performs a request; returns HTTP status or -1 on transport failure.
   int Request(const string method, const string path, const string body, string &response)
   {
      response = "";
      string url = m_baseUrl + path;
      string headers = "Content-Type: application/json\r\n";
      if(StringLen(m_token) > 0)
         headers += "Authorization: Bearer " + m_token + "\r\n";

      char post[];
      char result[];
      string resultHeaders;
      int dataSize = 0;

      if(StringLen(body) > 0)
      {
         dataSize = StringToCharArray(body, post, 0, WHOLE_ARRAY, CP_UTF8);
         // StringToCharArray appends a terminating null; drop it from the payload
         if(dataSize > 0) ArrayResize(post, dataSize - 1);
         dataSize = ArraySize(post);
      }

      ResetLastError();
      int status = WebRequest(method, url, headers, m_timeoutMs, post, dataSize, result, resultHeaders);
      if(status == -1)
      {
         int err = GetLastError();
         Print("UniversalMT5: WebRequest failed for ", method, " ", path, " error ", err,
               " (check Tools > Options > Expert Advisors > Allow WebRequest for ", m_baseUrl, ")");
         return -1;
      }
      response = CharArrayToString(result, 0, ArraySize(result), CP_UTF8);
      return status;
   }

   int Get(const string path, string &response) { return Request("GET", path, "", response); }

   int Post(const string path, const CJsonBuilder &body, string &response)
   {
      return Request("POST", path, body.ToString(), response);
   }
};
