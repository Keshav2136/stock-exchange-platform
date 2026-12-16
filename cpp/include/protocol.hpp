#pragma once

#include <string>

#include "matching_engine.hpp"

namespace exchange {

// JSON-lines protocol for driving the engine from another process (the
// Java web app uses this in matching.engine=cpp mode). One JSON object
// per line in each direction; prices are integer cents.
//
//   {"cmd":"ping"}
//     -> {"ok":true,"type":"pong"}
//   {"cmd":"new","client_id":42,"owner":"demo","symbol":"ACME",
//    "side":"BUY","type":"LIMIT","price_cents":10100,"quantity":10}
//     -> {"ok":true,"type":"ack","client_id":42,"engine_id":7,"filled":10,
//         "remaining":0,"resting":false,
//         "trades":[{"symbol":"ACME","price_cents":10050,"quantity":10,
//                     "buy_engine_id":7,"sell_engine_id":3}]}
//     -> {"ok":false,"type":"reject","client_id":42,"error":"..."}
//   {"cmd":"cancel","engine_id":3}
//     -> {"ok":true,"type":"cancelled","engine_id":3,"removed":true}
//   {"cmd":"book","symbol":"ACME"}
//     -> {"ok":true,"type":"book","symbol":"ACME",
//         "bids":[{"price_cents":9950,"quantity":100,"orders":1}],"asks":[...]}
//   {"cmd":"quit"} -> {"ok":true,"type":"bye"}
//
// Market orders omit price_cents (or send null). Owner may be omitted or
// empty for no self-trade prevention. client_id is echoed back so the
// caller can correlate replies with its own records; engine ids are
// assigned by the engine and are what trades/cancels refer to.
std::string handle_protocol_line(MatchingEngine& engine, const std::string& line);

}  // namespace exchange
