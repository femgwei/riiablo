// Prepare one fixed native monster target, then detach before capture.
// Damaging Barbarian fixtures keep the target alive through the normal hit.
#define D2_FALLEN_HELPERS_ONLY
#include "d2game_fallen_death.cpp"

int wmain(int argc, wchar_t** argv) {
  SetErrorMode(SEM_FAILCRITICALERRORS | SEM_NOGPFAULTERRORBOX | SEM_NOOPENFILEERRORBOX);
  const bool taunt = argc == 5 && std::wstring(argv[4]) == L"barbarian-taunt";
  const bool battleCry = argc == 5 && std::wstring(argv[4]) == L"barbarian-battle-cry";
  const bool warCry = argc == 5 && std::wstring(argv[4]) == L"barbarian-war-cry";
  const bool howl = argc == 5 && std::wstring(argv[4]) == L"barbarian-howl";
  const bool bash = argc == 5 && std::wstring(argv[4]) == L"barbarian-bash";
  const bool stun = argc == 5 && std::wstring(argv[4]) == L"barbarian-stun";
  const bool concentrate = argc == 5 && std::wstring(argv[4]) == L"barbarian-concentrate";
  const bool berserk = argc == 5 && std::wstring(argv[4]) == L"barbarian-berserk";
  const bool doubleSwing = argc == 5 && std::wstring(argv[4]) == L"barbarian-double-swing";
  const bool doubleThrow = argc == 5 && std::wstring(argv[4]) == L"barbarian-double-throw";
  const bool frenzy = argc == 5 && std::wstring(argv[4]) == L"barbarian-frenzy";
  const bool charge = argc == 5 && std::wstring(argv[4]) == L"paladin-charge";
  const bool smite = argc == 5 && std::wstring(argv[4]) == L"paladin-smite";
  const bool zeal = argc == 5 && std::wstring(argv[4]) == L"paladin-zeal";
  const bool sacrifice = argc == 5 && std::wstring(argv[4]) == L"paladin-sacrifice";
  const bool vengeance = argc == 5 && std::wstring(argv[4]) == L"paladin-vengeance";
  const bool conversion = argc == 5 && std::wstring(argv[4]) == L"paladin-conversion";
  const bool holyBolt = argc == 5 && std::wstring(argv[4]) == L"paladin-holy-bolt";
  const bool fist = argc == 5 && std::wstring(argv[4]) == L"paladin-fist-of-heavens";
  const bool paladin = charge || smite || zeal || sacrifice || vengeance || conversion || holyBolt || fist;
  const bool overrideLife = paladin || frenzy || warCry || bash || stun || concentrate || berserk || doubleSwing || doubleThrow;
  if (argc != 4 && !taunt && !battleCry && !howl && !overrideLife) return 2;
  CastController d; bool success = false;
  bool statsChanged = false;
  U monster = 0, player = 0, frame = 0;
  auto output = std::filesystem::absolute(argv[3]);
  try {
    require(std::filesystem::create_directory(output), "Output directory must be new");
    d.pid = std::stoul(argv[1]); auto root = std::filesystem::absolute(argv[2]);
    enableDebugPrivilege();
    d.process = OpenProcess(PROCESS_ALL_ACCESS, FALSE, d.pid); require(d.process != nullptr, "OpenProcess");
    wchar_t image[32768]{}; DWORD chars = 32768;
    require(QueryFullProcessImageNameW(d.process, 0, image, &chars), "Process identity");
    require(std::filesystem::equivalent(image, root / L"D2v110各版本免CD全功能启动.exe"), "Wrong loader");
    fileHash(root / L"D2Game.dll", "2bd92fb25e3e4b8269930712620ba9db00cdc1aa44569d87dc4aba76553272b6");
    fileHash(root / L"D2Common.dll", "b9d1a27c6a35992932c7c47438d02e5269f878e899f6e614d507902cecd1beab");
    Module gm = module(d.pid, L"D2Game.dll", root), cm = module(d.pid, L"D2Common.dll", root);
    U entry = gm.base + 0x86D0, spawn = gm.base + 0x3A090;
    U getStat = cm.base + 0x77C30, setStat = cm.base + 0x77AB0;
    signature(d, entry, {0x83,0xEC,8,0x53,0x56,0x57,0x8B,0xF9,0xBB,1,0,0,0});
    signature(d, spawn, {0x83,0xEC,0x28,0x56,0x8B,0x74,0x24,0x38,0x33,0xC0});
    signature(d, setStat, {0x8B,0x44,0x24,0x0C,0x53,0x8B,0x5C,0x24,0x0C});
    signature(d, getStat, {0x8B,0x44,0x24,4,0x55,0x85,0xC0,0x75,4,0x5D,0xC2,0x0C,0});
    require(DebugActiveProcess(d.pid), "Attach"); d.attached = true;
    require(DebugSetProcessKillOnExit(FALSE), "Disable kill on debugger exit");
    d.waitBreakpoint(0, 3000, true); d.arm(entry); d.resume();
    CONTEXT original = d.waitBreakpoint(entry, 5000); d.gameThread = d.event.dwThreadId;
    U game = original.Ecx, ret = d.get(original.Esp), act = d.get(game + 0xBC);
    validateGame(d, game, d.get(act + 0xC), player);
    char name[16]{}; d.read(d.get(player + 0x14), name, 16);
    const char* expectedName = fist ? "CXPalFist" : holyBolt ? "CXPalBolt" : conversion ? "CXPalConv" : vengeance ? "CXPalVeng"
        : sacrifice ? "CXPalSac" : zeal ? "CXPalZeal"
        : smite ? "CXPalSmite" : charge ? "CXPalCharge" : frenzy ? "CXBarbFrenzy" : doubleThrow ? "CXBarbThrow" : doubleSwing ? "CXBarbSwing" : berserk ? "CXBarbBerserk" : concentrate ? "CXBarbConc" : stun ? "CXBarbStun"
        : bash ? "CXBarbBash" : howl ? "CXBarbHowl" : warCry ? "CXBarbWarCry"
        : battleCry ? "CXBarbCry" : taunt ? "CXBarbTaunt" : "CXNecro";
    const U expectedClass = paladin ? 3 : argc == 5 ? 4 : 2;
    require(std::memcmp(name, expectedName, std::strlen(expectedName) + 1) == 0
        && d.get(player + 4) == expectedClass, "Wrong target fixture character");
    U room = d.get(d.get(player + 0x2C) + 0x1C);
    require(d.get(d.get(d.get(room + 0x38)) + 4) == 2, "Require Blood Moor");
    auto pp = position(d, player);
    auto point = doubleThrow || charge || holyBolt || fist ? targetPosition(d, room, pp.first, pp.second, output, 9, 12)
        : targetPosition(d, room, pp.first, pp.second, output);
    const U targetClass = holyBolt ? 5 : 19;
    monster = d.call(original, ret, spawn, game, room, {point.first, point.second, targetClass, 1, 0});
    require(monster && d.get(monster + 4) == targetClass && d.get(monster + 0x80) == game, "Target identity");
    U secondary = 0;
    if (paladin) {
      U deleteEvent = gm.base + 0x4840;
      signature(d, deleteEvent, {0x55,0x8B,0xE9,0x8B,0xCA,0xE8,0xF6,0x85,0x08,0});
      d.call(original, ret, deleteEvent, game, monster, {2,0});
      if (fist) {
        auto next = targetPosition(d, room, point.first, point.second, output, 5, 8);
        secondary = d.call(original, ret, spawn, game, room, {next.first, next.second, 5, 1, 0});
        require(secondary && d.get(secondary + 4) == 5 && d.get(secondary + 0x80) == game,
            "Undead secondary target identity");
        d.call(original, ret, deleteEvent, game, secondary, {2,0});
      }
    }
    constexpr U fixtureLife = 1000u << 8;
    if (overrideLife) {
      for (U stat : {7u, 6u}) {
        statsChanged = true;
        d.call(original, ret, setStat, 0, 0, {monster, stat, fixtureLife, 0});
        require(d.call(original, ret, getStat, 0, 0, {monster, stat, 0}) == fixtureLife, "Fixture life readback");
      }
    }
    frame = d.get(game + 0xA8);
    auto mp = position(d, monster);
    std::ofstream identity(output / "identity.json");
    identity << "{\"player_id\":" << d.get(player + 0xC)
      << ",\"target_id\":" << d.get(monster + 0xC) << ",\"target_class\":" << targetClass
      << ",\"server_frame\":" << frame << ",\"player_position\":[" << pp.first << ',' << pp.second
      << "],\"target_position\":[" << mp.first << ',' << mp.second << "]"
      << ",\"target_stats_changed\":" << (statsChanged ? "true" : "false")
      << ",\"synthetic_damage_call\":false"
      << (overrideLife ? ",\"target_hitpoints\":1000,\"target_maxhp\":1000" : "")
      << ",\"native_ai_after_detach\":" << (paladin ? "false" : "true")
      << ",\"secondary_target_id\":" << (secondary ? d.get(secondary + 0xC) : 0)
      << ",\"lifetime\":\"owned private game closes after capture\"}";
    success = true;
  } catch (const std::exception& error) { std::cerr << error.what() << '\n'; }
  bool cleaned = d.cleanup();
  auto save = [&]() {
  std::ofstream summary(output / "summary.json");
  summary << "{\"status\":\"" << (success && cleaned ? "passed" : "failed")
    << "\",\"detached\":" << (d.detached ? "true" : "false")
    << ",\"cleanup_confirmed\":" << (cleaned ? "true" : "false")
    << ",\"target_preserved_for_capture\":" << (success ? "true" : "false")
    << ",\"target_stats_changed\":" << (statsChanged ? "true" : "false")
    << ",\"synthetic_damage_call\":false}";
  };
  save();
  while (d.attached && !cleaned) { Sleep(1000); cleaned = d.cleanup(); }
  save();
  return success && cleaned ? 0 : 1;
}
