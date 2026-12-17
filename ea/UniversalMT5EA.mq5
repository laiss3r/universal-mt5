//+------------------------------------------------------------------+
//| UniversalMT5EA.mq5 - Universal MT5 Expert Advisor                  |
//|                                                                    |
//| Runs on a Windows MT5 terminal/VPS and keeps the Universal MT5     |
//| backend synchronized: authentication, balances, positions, deals,  |
//| market candles, and execution of authorized trading commands.      |
//|                                                                    |
//| The EA enforces risk limits locally (defense in depth) as well as   |
//| on the server. Never commit the API secret to version control.     |
//+------------------------------------------------------------------+
#property copyright "Universal MT5"
#property version   "1.00"
#property description "Universal MT5 bridge EA: sync + secure order execution"
#property strict

#include <Trade/Trade.mqh>
#include "UmtJson.mqh"
#include "UmtHttp.mqh"

//--- inputs
input string InpBackendUrl      = "https://127.0.0.1:8000";  // Backend base URL
input string InpAccountId       = "";                        // Account ID from the Universal MT5 app
input string InpApiSecret       = "";                        // EA API secret (keep private!)
input long   InpMagic           = 26051987;                  // Magic number for EA orders
input int    InpPollMs          = 1000;                      // Command poll interval (ms)
input int    InpSyncSec         = 10;                        // Full sync interval (seconds)
input int    InpHttpTimeoutMs   = 10000;                     // HTTP timeout (ms)
input bool   InpManageAll       = false;                     // Manage ALL positions (not only magic)
input bool   InpClientRisk      = true;                      // Enforce risk limits client-side
input int    InpMaxPositions    = 5;                         // Max open positions (client-side)
input double InpMaxDailyLossPc  = 5.0;                       // Max daily loss %% (client-side)
input double InpMaxDrawdownPc   = 15.0;                      // Max drawdown %% (client-side)
input bool   InpUseServerRisk   = true;                      // Use risk limits pushed by the server
input int    InpSlippagePts     = 20;                        // Max slippage (points)

//--- globals
CUmtHttp   g_http;
CTrade     g_trade;
string     g_symbolCache[];
bool       g_tradingEnabled = true;
int        g_lastSyncMin = -1;
datetime   g_dayAnchor = 0;
double     g_dayStartBalance = 0.0;
double     g_peakEquity = 0.0;
long       g_pendingCommands = 0;
double     g_serverMaxDailyLossPc = 5.0;
double     g_serverMaxDrawdownPc = 15.0;
int        g_serverMaxPositions = 5;

//+------------------------------------------------------------------+
int OnInit()
{
   if(StringLen(InpAccountId) == 0 || StringLen(InpApiSecret) == 0)
   {
      Print("UniversalMT5: InpAccountId and InpApiSecret are required. Get them from the Android app (Account > EA setup).");
      return INIT_PARAMETERS_INCORRECT;
   }

   g_http.Init(InpBackendUrl, InpHttpTimeoutMs);
   g_trade.SetExpertMagicNumber(InpMagic);
   g_trade.SetDeviationInPoints(InpSlippagePts);
   g_trade.SetTypeFillingBySymbol(_Symbol);

   if(!Authenticate())
   {
      Print("UniversalMT5: initial authentication failed; will retry on timer.");
   }

   EventSetMillisecondTimer(InpPollMs);
   Print("UniversalMT5: started. account=", InpAccountId, " magic=", InpMagic, " poll=", InpPollMs, "ms");
   return INIT_SUCCEEDED;
}

//+------------------------------------------------------------------+
void OnDeinit(const int reason)
{
   EventKillTimer();
   SendDisconnect();
}

//+------------------------------------------------------------------+
void OnTick()
{
   ApplyTrailingAndBreakEven();
}

//+------------------------------------------------------------------+
void OnTimer()
{
   if(!g_http.HasToken())
   {
      if(!Authenticate())
         return;
   }

   Heartbeat();
   PullAndExecuteCommands();
   ManageTrailingFromTimer();

   MqlDateTime dt;
   TimeToStruct(TimeCurrent(), dt);
   int minuteSlot = dt.hour * 60 + dt.min;
   if(minuteSlot != g_lastSyncMin && (dt.min * 60 + dt.sec) % max(InpSyncSec, 10) < 3)
   {
      g_lastSyncMin = minuteSlot;
      SyncPositions();
      SyncDeals();
      SyncCandles();
      SyncSymbols();
   }
}

//+------------------------------------------------------------------+
//| Authentication: exchanges the account secret for a bearer token.   |
//+------------------------------------------------------------------+
bool Authenticate()
{
   CJsonBuilder body;
   body.BeginObject();
   body.AddString("account_id", InpAccountId);
   body.AddString("api_secret", InpApiSecret);
   body.AddString("client_version", "1.0.0");
   body.AddString("terminal", TerminalInfoString(TERMINAL_COMPANY) + " " + TerminalInfoString(TERMINAL_NAME));
   body.EndObject();

   string response = "";
   int status = g_http.Request("POST", "/api/v1/ea/auth", body.ToString(), response);
   if(status != 200)
   {
      Print("UniversalMT5: auth failed status=", status, " body=", response);
      return false;
   }

   CJsonValue root;
   if(!CJsonParser::Parse(response, root))
   {
      Print("UniversalMT5: auth response parse failed");
      return false;
   }
   string token = root.GetString("token");
   if(StringLen(token) == 0)
   {
      Print("UniversalMT5: auth response has no token");
      return false;
   }
   g_http.SetToken(token);
   Print("UniversalMT5: authenticated, token expires in ", root.GetLong("expires_in"), "s");
   return true;
}

//+------------------------------------------------------------------+
void SendDisconnect()
{
   if(!g_http.HasToken()) return;
   string response;
   g_http.Request("POST", "/api/v1/ea/disconnect", "", response);
}

//+------------------------------------------------------------------+
//| Heartbeat: reports account state and receives risk limits.         |
//+------------------------------------------------------------------+
void Heartbeat()
{
   CJsonBuilder body;
   body.BeginObject();
   body.AddInt("account_login", (long)AccountInfoInteger(ACCOUNT_LOGIN));
   body.AddString("server", AccountInfoString(ACCOUNT_SERVER));
   body.AddString("currency", AccountInfoString(ACCOUNT_CURRENCY));
   body.AddNumber("balance", AccountInfoDouble(ACCOUNT_BALANCE), 2);
   body.AddNumber("equity", AccountInfoDouble(ACCOUNT_EQUITY), 2);
   body.AddNumber("margin", AccountInfoDouble(ACCOUNT_MARGIN), 2);
   body.AddNumber("free_margin", AccountInfoDouble(ACCOUNT_MARGIN_FREE), 2);
   body.AddInt("leverage", (long)AccountInfoInteger(ACCOUNT_LEVERAGE));
   body.AddInt("open_positions", CountPositions());
   body.AddString("terminal", TerminalInfoString(TERMINAL_COMPANY));
   body.AddBool("trading_allowed_by_terminal", (bool)MQLInfoInteger(MQL_TRADE_ALLOWED) && (bool)TerminalInfoInteger(TERMINAL_TRADE_ALLOWED));
   body.EndObject();

   string response = "";
   int status = g_http.Request("POST", "/api/v1/ea/heartbeat", body.ToString(), response);
   if(status == 401)
   {
      g_http.SetToken("");
      Authenticate();
      return;
   }
   if(status != 200)
      return;

   CJsonValue root;
   if(!CJsonParser::Parse(response, root))
      return;

   g_tradingEnabled = root.GetBool("trading_enabled", true);
   g_pendingCommands = root.GetLong("pending_commands", 0);

   CJsonValue *limits = root.Get("risk_limits");
   if(InpUseServerRisk && limits != NULL)
   {
      g_serverMaxDailyLossPc = limits.GetDouble("max_daily_loss_percent", InpMaxDailyLossPc);
      g_serverMaxDrawdownPc = limits.GetDouble("max_drawdown_percent", InpMaxDrawdownPc);
      g_serverMaxPositions = (int)limits.GetLong("max_open_positions", InpMaxPositions);
   }

   UpdateEquityAnchors();
}

//+------------------------------------------------------------------+
//| Keeps the daily-loss and drawdown anchors consistent.             |
//+------------------------------------------------------------------+
void UpdateEquityAnchors()
{
   double balance = AccountInfoDouble(ACCOUNT_BALANCE);
   double equity = AccountInfoDouble(ACCOUNT_EQUITY);

   MqlDateTime dt;
   TimeToStruct(TimeCurrent(), dt);
   datetime today = StringToTime(IntegerToString(dt.year) + "." + IntegerToString(dt.mon) + "." + IntegerToString(dt.day));

   if(g_dayAnchor != today)
   {
      g_dayAnchor = today;
      g_dayStartBalance = balance;
      g_peakEquity = equity;
      return;
   }
   if(equity > g_peakEquity)
      g_peakEquity = equity;
}

//+------------------------------------------------------------------+
//| Command polling and execution.                                    |
//+------------------------------------------------------------------+
void PullAndExecuteCommands()
{
   string response = "";
   int status = g_http.Get("/api/v1/ea/commands?limit=50", response);
   if(status == 401)
   {
      g_http.SetToken("");
      Authenticate();
      return;
   }
   if(status != 200)
      return;

   CJsonValue root;
   if(!CJsonParser::Parse(response, root) || !root.IsArray())
      return;

   for(int i = 0; i < root.Size(); i++)
   {
      CJsonValue *cmd = root.values[i];
      if(cmd == NULL) continue;
      ExecuteCommand(cmd);
   }
}

//+------------------------------------------------------------------+
void ExecuteCommand(CJsonValue *cmd)
{
   string id = cmd.GetString("id");
   string action = cmd.GetString("action");
   string side = cmd.GetString("side");
   string symbol = cmd.GetString("symbol");
   double volume = NormalizeDouble(cmd.GetDouble("volume"), 2);
   double sl = cmd.GetDouble("sl");
   double tp = cmd.GetDouble("tp");
   long ticket = cmd.GetLong("position_ticket");
   string comment = cmd.GetString("comment");

   Print("UniversalMT5: command ", id, " action=", action, " side=", side, " symbol=", symbol, " vol=", volume);

   //--- emergency stop: never open when trading is halted (closes still allowed)
   if(action == "open" && !g_tradingEnabled)
   {
      ReportResult(id, "rejected", 0, 0, 0, 0, 0, "RISK_LIMIT", "Trading halted by operator");
      return;
   }

   //--- client-side risk gates
   if(action == "open" && InpClientRisk)
   {
      double maxLoss = InpUseServerRisk ? g_serverMaxDailyLossPc : InpMaxDailyLossPc;
      double maxDd = InpUseServerRisk ? g_serverMaxDrawdownPc : InpMaxDrawdownPc;
      int maxPos = InpUseServerRisk ? g_serverMaxPositions : InpMaxPositions;

      if(CountPositions() >= maxPos)
      {
         ReportResult(id, "rejected", 0, 0, 0, 0, 0, "RISK_LIMIT", "MAX_POSITIONS_EXCEEDED");
         return;
      }
      double dailyLoss = (g_dayStartBalance > 0) ? (g_dayStartBalance - AccountInfoDouble(ACCOUNT_EQUITY)) / g_dayStartBalance * 100.0 : 0.0;
      if(dailyLoss >= maxLoss && dailyLoss > 0)
      {
         ReportResult(id, "rejected", 0, 0, 0, 0, 0, "RISK_LIMIT", "MAX_DAILY_LOSS_REACHED");
         return;
      }
      double dd = (g_peakEquity > 0) ? (g_peakEquity - AccountInfoDouble(ACCOUNT_EQUITY)) / g_peakEquity * 100.0 : 0.0;
      if(dd >= maxDd && dd > 0)
      {
         ReportResult(id, "rejected", 0, 0, 0, 0, 0, "RISK_LIMIT", "MAX_DRAWDOWN_REACHED");
         return;
      }
   }

   bool ok = false;
   ulong orderTicket = 0;
   ulong dealTicket = 0;
   double fillPrice = 0.0;

   if(action == "open")
   {
      if(!SymbolSelect(symbol, true))
      {
         ReportResult(id, "error", 0, 0, 0, 0, 0, "UNKNOWN_SYMBOL", "Symbol not available on this terminal");
         return;
      }
      ENUM_ORDER_TYPE type = (side == "buy") ? ORDER_TYPE_BUY : ORDER_TYPE_SELL;
      double price = (type == ORDER_TYPE_BUY) ? SymbolInfoDouble(symbol, SYMBOL_ASK) : SymbolInfoDouble(symbol, SYMBOL_BID);
      ok = g_trade.PositionOpen(symbol, type, volume, price, sl, tp, comment);
   }
   else if(action == "close")
   {
      if(ticket > 0)
      {
         if(volume > 0 && PositionSelectByTicket(ticket))
         {
            double posVolume = PositionGetDouble(POSITION_VOLUME);
            if(volume < posVolume - SymbolInfoDouble(symbol, SYMBOL_VOLUME_MIN) / 2.0)
               ok = g_trade.PositionClosePartial(ticket, volume, InpSlippagePts);
            else
               ok = g_trade.PositionClose(ticket, InpSlippagePts);
         }
         else
            ok = g_trade.PositionClose(ticket, InpSlippagePts);
      }
   }
   else if(action == "modify")
   {
      if(ticket > 0 && PositionSelectByTicket(ticket))
      {
         double curSl = PositionGetDouble(POSITION_SL);
         double curTp = PositionGetDouble(POSITION_TP);
         double newSl = (sl > 0) ? sl : curSl;
         double newTp = (tp > 0) ? tp : curTp;
         ok = g_trade.PositionModify(ticket, newSl, newTp);
      }
   }

   if(ok)
   {
      orderTicket = g_trade.ResultOrder();
      dealTicket = g_trade.ResultDeal();
      fillPrice = g_trade.ResultPrice();
      ReportResult(id, "filled", (long)orderTicket, (long)dealTicket, fillPrice, sl, tp, IntegerToString(g_trade.ResultRetcode()), g_trade.ResultRetcodeDescription());
   }
   else
   {
      ReportResult(id, "error", 0, 0, 0, sl, tp, IntegerToString(g_trade.ResultRetcode()), g_trade.ResultRetcodeDescription());
   }
}

//+------------------------------------------------------------------+
void ReportResult(const string id, const string status, const long orderTicket, const long dealTicket,
                  const double price, const double sl, const double tp, const string retcode, const string message)
{
   CJsonBuilder body;
   body.BeginObject();
   body.AddString("status", status);
   body.AddInt("ticket", orderTicket);
   body.AddInt("deal_ticket", dealTicket);
   body.AddNumber("price", price, 8);
   body.AddNumber("sl", sl, 8);
   body.AddNumber("tp", tp, 8);
   body.AddString("retcode", retcode);
   body.AddString("message", message);
   body.EndObject();

   string response;
   int code = g_http.Request("POST", "/api/v1/ea/commands/" + id + "/result", body.ToString(), response);
   if(code != 200)
      Print("UniversalMT5: result report failed for command ", id, " status=", code);
}

//+------------------------------------------------------------------+
//| Position synchronization (full snapshot).                         |
//+------------------------------------------------------------------+
void SyncPositions()
{
   CJsonBuilder body;
   body.BeginObject();
   body.AddRaw("positions", BuildPositionsJson());
   body.AddBool("full", true);
   body.EndObject();

   string response;
   int status = g_http.Request("POST", "/api/v1/ea/positions", body.ToString(), response);
   if(status == 401) { g_http.SetToken(""); Authenticate(); }
}

string BuildPositionsJson()
{
   string out = "[";
   bool first = true;
   for(int i = PositionsTotal() - 1; i >= 0; i--)
   {
      ulong ticket = PositionGetTicket(i);
      if(ticket == 0) continue;
      if(!PositionSelectByTicket(ticket)) continue;
      long magic = PositionGetInteger(POSITION_MAGIC);
      if(!InpManageAll && magic != InpMagic) continue;

      if(!first) out += ",";
      first = false;
      out += "{";
      out += "\\"ticket\":" + IntegerToString((long)ticket);
      out += ",\\"symbol\\":\\"" + PositionGetString(POSITION_SYMBOL) + "\\"";
      out += ",\\"side\\":\\"" + (PositionGetInteger(POSITION_TYPE) == POSITION_TYPE_BUY ? "buy" : "sell") + "\\"";
      out += ",\\"volume\\":" + DoubleToString(PositionGetDouble(POSITION_VOLUME), 2);
      out += ",\\"open_price\\":" + DoubleToString(PositionGetDouble(POSITION_PRICE_OPEN), 8);
      out += ",\\"current_price\\":" + DoubleToString(PositionGetDouble(POSITION_PRICE_CURRENT), 8);
      out += ",\\"sl\\":" + DoubleToString(PositionGetDouble(POSITION_SL), 8);
      out += ",\\"tp\\":" + DoubleToString(PositionGetDouble(POSITION_TP), 8);
      out += ",\\"profit\\":" + DoubleToString(PositionGetDouble(POSITION_PROFIT), 2);
      out += ",\\"swap\\":" + DoubleToString(PositionGetDouble(POSITION_SWAP), 2);
      out += ",\\"commission\\":" + DoubleToString(PositionGetDouble(POSITION_COMMISSION), 2);
      out += ",\\"magic\\":" + IntegerToString(magic);
      out += ",\\"comment\\":\\"" + PositionGetString(POSITION_COMMENT) + "\\"";
      out += ",\\"opened_at\\":\\"" + TimeToString((datetime)PositionGetInteger(POSITION_TIME), TIME_DATE | TIME_SECONDS) + "\\"";
      out += "}";
   }
   out += "]";
   return out;
}

//+------------------------------------------------------------------+
//| Deal synchronization (incremental by time).                       |
//+------------------------------------------------------------------+
void SyncDeals()
{
   datetime from = TimeCurrent() - 7 * 24 * 3600; // last week, server dedupes
   if(!HistorySelect(from, TimeCurrent()))
      return;

   string out = "[";
   bool first = true;
   int total = HistoryDealsTotal();
   for(int i = 0; i < total; i++)
   {
      ulong deal = HistoryDealGetTicket(i);
      if(deal == 0) continue;
      long entry = HistoryDealGetInteger(deal, DEAL_ENTRY);
      if(!InpManageAll && HistoryDealGetInteger(deal, DEAL_MAGIC) != InpMagic) continue;

      if(!first) out += ",";
      first = false;
      out += "{";
      out += "\\"deal_ticket\":" + IntegerToString((long)deal);
      out += ",\\"order_ticket\":" + IntegerToString((long)HistoryDealGetInteger(deal, DEAL_ORDER));
      out += ",\\"symbol\\":\\"" + HistoryDealGetString(deal, DEAL_SYMBOL) + "\\"";
      out += ",\\"side\\":\\"" + (HistoryDealGetInteger(deal, DEAL_TYPE) == DEAL_TYPE_BUY ? "buy" : "sell") + "\\"";
      out += ",\\"entry\\":\\"" + (entry == DEAL_ENTRY_IN ? "in" : (entry == DEAL_ENTRY_OUT ? "out" : "inout")) + "\\"";
      out += ",\\"volume\\":" + DoubleToString(HistoryDealGetDouble(deal, DEAL_VOLUME), 2);
      out += ",\\"price\\":" + DoubleToString(HistoryDealGetDouble(deal, DEAL_PRICE), 8);
      out += ",\\"profit\\":" + DoubleToString(HistoryDealGetDouble(deal, DEAL_PROFIT), 2);
      out += ",\\"commission\\":" + DoubleToString(HistoryDealGetDouble(deal, DEAL_COMMISSION), 2);
      out += ",\\"swap\\":" + DoubleToString(HistoryDealGetDouble(deal, DEAL_SWAP), 2);
      out += ",\\"balance\\":" + DoubleToString(HistoryDealGetDouble(deal, DEAL_BALANCE), 2);
      out += ",\\"magic\\":" + IntegerToString((long)HistoryDealGetInteger(deal, DEAL_MAGIC));
      out += ",\\"comment\\":\\"" + HistoryDealGetString(deal, DEAL_COMMENT) + "\\"";
      out += ",\\"reason\\":\\"" + IntegerToString((int)HistoryDealGetInteger(deal, DEAL_REASON)) + "\\"";
      out += ",\\"occurred_at\\":\\"" + TimeToString((datetime)HistoryDealGetInteger(deal, DEAL_TIME), TIME_DATE | TIME_SECONDS) + "\\"";
      out += "}";
   }
   out += "]";

   if(first) return; // nothing new

   CJsonBuilder body;
   body.AddRaw("deals", out);
   string response;
   int status = g_http.Request("POST", "/api/v1/ea/deals", body.ToString(), response);
   if(status == 401) { g_http.SetToken(""); Authenticate(); }
}

//+------------------------------------------------------------------+
//| Candle synchronization for strategies and the mobile charts.      |
//+------------------------------------------------------------------+
void SyncCandles()
{
   // Ask the backend which symbols/timeframes it wants.
   string response = "";
   if(g_http.Get("/api/v1/ea/config", response) != 200) return;

   CJsonValue root;
   if(!CJsonParser::Parse(response, root)) return;

   CJsonValue *symbols = root.Get("candle_symbols");
   CJsonValue *tfs = root.Get("candle_timeframes");
   long bars = root.GetLong("candle_bars", 300);
   if(symbols == NULL || tfs == NULL) return;

   for(int s = 0; s < symbols.Size(); s++)
   {
      string symbol = symbols.values[s].AsString();
      if(!SymbolSelect(symbol, true)) continue;
      for(int t = 0; t < tfs.Size(); t++)
         SendCandles(symbol, tfs.values[t].AsString(), (int)bars);
   }
}

void SendCandles(const string symbol, const string tfName, const int bars)
{
   ENUM_TIMEFRAMES tf = TimeframeFromString(tfName);
   MqlRates rates[];
   ArraySetAsSeries(rates, true);
   int copied = CopyRates(symbol, tf, 1, bars, rates); // skip the still-forming bar (index 0)
   if(copied <= 0) return;

   string out = "[";
   for(int i = 0; i < copied; i++)
   {
      if(i > 0) out += ",";
      out += "{";
      out += "\\"time\\":" + IntegerToString((long)rates[i].time);
      out += ",\\"open\\":" + DoubleToString(rates[i].open, 8);
      out += ",\\"high\\":" + DoubleToString(rates[i].high, 8);
      out += ",\\"low\\":" + DoubleToString(rates[i].low, 8);
      out += ",\\"close\\":" + DoubleToString(rates[i].close, 8);
      out += ",\\"tick_volume\\":" + IntegerToString((long)rates[i].tick_volume);
      out += "}";
   }
   out += "]";

   CJsonBuilder body;
   body.AddString("symbol", symbol);
   body.AddString("timeframe", tfName);
   body.AddRaw("candles", out);

   string response;
   int status = g_http.Request("POST", "/api/v1/ea/candles", body.ToString(), response);
   if(status == 401) { g_http.SetToken(""); Authenticate(); }
}

//+------------------------------------------------------------------+
//| Symbol specification sync (feeds risk sizing server-side).        |
//+------------------------------------------------------------------+
void SyncSymbols()
{
   CJsonBuilder body;
   body.AddRaw("symbols", BuildSymbolsJson());
   string response;
   int status = g_http.Request("POST", "/api/v1/ea/symbols", body.ToString(), response);
   if(status == 401) { g_http.SetToken(""); Authenticate(); }
}

string BuildSymbolsJson()
{
   string out = "[";
   bool first = true;
   for(int i = SymbolsTotal(false) - 1; i >= 0 && i > SymbolsTotal(false) - 200; i--)
   {
      string symbol = SymbolName(i, false);
      if(!SymbolSelect(symbol, true)) continue;
      if(!first) out += ",";
      first = false;
      out += "{";
      out += "\\"symbol\\":\\"" + symbol + "\\"";
      out += ",\\"description\\":\\"" + SymbolInfoString(symbol, SYMBOL_DESCRIPTION) + "\\"";
      out += ",\\"digits\\":" + IntegerToString((int)SymbolInfoInteger(symbol, SYMBOL_DIGITS));
      out += ",\\"point\\":" + DoubleToString(SymbolInfoDouble(symbol, SYMBOL_POINT), 10);
      out += ",\\"tick_size\\":" + DoubleToString(SymbolInfoDouble(symbol, SYMBOL_TRADE_TICK_SIZE), 10);
      out += ",\\"tick_value\\":" + DoubleToString(SymbolInfoDouble(symbol, SYMBOL_TRADE_TICK_VALUE), 8);
      out += ",\\"lot_step\\":" + DoubleToString(SymbolInfoDouble(symbol, SYMBOL_VOLUME_STEP), 8);
      out += ",\\"min_lot\\":" + DoubleToString(SymbolInfoDouble(symbol, SYMBOL_VOLUME_MIN), 8);
      out += ",\\"max_lot\\":" + DoubleToString(SymbolInfoDouble(symbol, SYMBOL_VOLUME_MAX), 8);
      out += ",\\"contract_size\\":" + DoubleToString(SymbolInfoDouble(symbol, SYMBOL_TRADE_CONTRACT_SIZE), 4);
      out += ",\\"bid\\":" + DoubleToString(SymbolInfoDouble(symbol, SYMBOL_BID), 8);
      out += ",\\"ask\\":" + DoubleToString(SymbolInfoDouble(symbol, SYMBOL_ASK), 8);
      out += ",\\"spread\\":" + IntegerToString((int)SymbolInfoInteger(symbol, SYMBOL_SPREAD));
      out += ",\\"trading_mode\\":\\"" + (SymbolInfoInteger(symbol, SYMBOL_TRADE_MODE) == SYMBOL_TRADE_MODE_DISABLED ? "disabled" : "enabled") + "\\"";
      out += "}";
   }
   out += "]";
   return out;
}

//+------------------------------------------------------------------+
//| Trailing stop + break-even management.                            |
//+------------------------------------------------------------------+
void ApplyTrailingAndBreakEven()
{
   double maxLoss = InpUseServerRisk ? g_serverMaxDailyLossPc : InpMaxDailyLossPc;
   double maxDd = InpUseServerRisk ? g_serverMaxDrawdownPc : InpMaxDrawdownPc;
   for(int i = PositionsTotal() - 1; i >= 0; i--)
   {
      ulong ticket = PositionGetTicket(i);
      if(ticket == 0 || !PositionSelectByTicket(ticket)) continue;
      long magic = PositionGetInteger(POSITION_MAGIC);
      if(!InpManageAll && magic != InpMagic) continue;

      string symbol = PositionGetString(POSITION_SYMBOL);
      double point = SymbolInfoDouble(symbol, SYMBOL_POINT);
      if(point <= 0) continue;

      double open = PositionGetDouble(POSITION_PRICE_OPEN);
      double sl = PositionGetDouble(POSITION_SL);
      double tp = PositionGetDouble(POSITION_TP);
      long type = PositionGetInteger(POSITION_TYPE);
      double bid = SymbolInfoDouble(symbol, SYMBOL_BID);
      double ask = SymbolInfoDouble(symbol, SYMBOL_ASK);
      double profitPts = (type == POSITION_TYPE_BUY) ? (bid - open) / point : (open - ask) / point;

      // Break-even after 200 points of profit
      if(profitPts >= 200.0 && (type == POSITION_TYPE_BUY ? sl < open : sl > open || sl == 0))
      {
         double be = (type == POSITION_TYPE_BUY) ? open + 20.0 * point : open - 20.0 * point;
         if(type == POSITION_TYPE_BUY && (sl < be || sl == 0)) g_trade.PositionModify(ticket, be, tp);
         if(type == POSITION_TYPE_SELL && (sl > be || sl == 0)) g_trade.PositionModify(ticket, be, tp);
         continue;
      }

      // Trailing stop after 300 points of profit, 150 point distance
      if(profitPts >= 300.0)
      {
         double trail = (type == POSITION_TYPE_BUY) ? bid - 150.0 * point : ask + 150.0 * point;
         if(type == POSITION_TYPE_BUY && (sl == 0 || trail > sl))
            g_trade.PositionModify(ticket, trail, tp);
         else if(type == POSITION_TYPE_SELL && (sl == 0 || trail < sl))
            g_trade.PositionModify(ticket, trail, tp);
      }
   }
}

void ManageTrailingFromTimer() { /* trailing handled on tick; timer keeps it responsive for flat markets */ }

//+------------------------------------------------------------------+
int CountPositions()
{
   int count = 0;
   for(int i = PositionsTotal() - 1; i >= 0; i--)
   {
      ulong ticket = PositionGetTicket(i);
      if(ticket == 0 || !PositionSelectByTicket(ticket)) continue;
      if(!InpManageAll && PositionGetInteger(POSITION_MAGIC) != InpMagic) continue;
      count++;
   }
   return count;
}

//+------------------------------------------------------------------+
ENUM_TIMEFRAMES TimeframeFromString(const string name)
{
   if(name == "M1") return PERIOD_M1;
   if(name == "M5") return PERIOD_M5;
   if(name == "M15") return PERIOD_M15;
   if(name == "M30") return PERIOD_M30;
   if(name == "H1") return PERIOD_H1;
   if(name == "H4") return PERIOD_H4;
   if(name == "D1") return PERIOD_D1;
   if(name == "W1") return PERIOD_W1;
   if(name == "MN1") return PERIOD_MN1;
   return PERIOD_M15;
}
//+------------------------------------------------------------------+
