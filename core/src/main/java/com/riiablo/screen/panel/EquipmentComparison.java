package com.riiablo.screen.panel;

import com.badlogic.gdx.scenes.scene2d.Actor;
import com.badlogic.gdx.scenes.scene2d.Group;
import com.badlogic.gdx.scenes.scene2d.InputEvent;
import com.badlogic.gdx.scenes.scene2d.Stage;
import com.badlogic.gdx.scenes.scene2d.Touchable;
import com.badlogic.gdx.scenes.scene2d.ui.Table;
import com.badlogic.gdx.scenes.scene2d.utils.ClickListener;
import com.badlogic.gdx.utils.Align;
import com.riiablo.Riiablo;
import com.riiablo.attributes.AttributesUpdater;
import com.riiablo.attributes.Stat;
import com.riiablo.attributes.StatRef;
import com.riiablo.item.BodyLoc;
import com.riiablo.item.Item;
import com.riiablo.item.ItemLabeler;
import com.riiablo.item.Location;
import com.riiablo.item.StoreLoc;
import com.riiablo.save.ItemData;
import com.riiablo.widget.Label;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/** Read-only inventory inspection. Use independent tables, never reparent the normal tooltip. */
final class EquipmentComparison extends Group {
  static List<Item> equipped(ItemData data, Item candidate) {
    List<Item> matches = new ArrayList<>(2);
    if (candidate == null || candidate.typeEntry == null || candidate.typeEntry.BodyLoc == null)
      return matches;
    for (String code : candidate.typeEntry.BodyLoc) {
      if (code == null || code.isEmpty()) continue;
      for (BodyLoc loc : BodyLoc.values()) {
        if (loc == BodyLoc.NONE || !loc.name().equalsIgnoreCase(code.trim())) continue;
        Item worn = data.getEquipped(loc);
        if (worn != null && worn != candidate && !matches.contains(worn)) matches.add(worn);
      }
    }
    return matches;
  }

  EquipmentComparison(Stage stage, ItemData data, Item candidate, AttributesUpdater updater,
      BooleanSupplier current) {
    setSize(stage.getWidth(), stage.getHeight());
    setTouchable(Touchable.enabled);
    List<Item> matches = equipped(data, candidate);
    long revision = data.equipmentRevision();
    Table content = new Table();
    content.setBackground(Label.MODAL);
    content.pad(12);
    content.add(title("pad_candidate")).pad(6);
    for (Item worn : matches) content.add(title("pad_equipped")).pad(6);
    content.row();
    content.add(details(candidate, updater)).top().pad(4);
    for (Item worn : matches) content.add(details(worn, updater)).top().pad(4);
    content.row();
    Table[] differences = new Table[matches.size()];
    boolean any = false;
    for (int i = 0; i < matches.size(); i++) {
      Item worn = matches.get(i);
      Table changes = differences[i] = new Table();
      difference(changes, candidate, worn, Stat.armorclass, "ItemStats1h");
      if (candidate.type.is(com.riiablo.item.Type.WEAP) && worn.type.is(com.riiablo.item.Type.WEAP)) {
        difference(changes, candidate, worn, Stat.mindamage, "pad_min_damage");
        difference(changes, candidate, worn, Stat.maxdamage, "pad_max_damage");
        difference(changes, candidate, worn, Stat.secondary_mindamage, "pad_min_two");
        difference(changes, candidate, worn, Stat.secondary_maxdamage, "pad_max_two");
      }
      bonus(changes, candidate, worn, Stat.strength, "pad_strength");
      bonus(changes, candidate, worn, Stat.dexterity, "pad_dexterity");
      bonus(changes, candidate, worn, Stat.fireresist, "pad_fire");
      bonus(changes, candidate, worn, Stat.coldresist, "pad_cold");
      bonus(changes, candidate, worn, Stat.lightresist, "pad_light");
      bonus(changes, candidate, worn, Stat.poisonresist, "pad_poison");
      bonus(changes, candidate, worn, Stat.item_fasterattackrate, "pad_speed");
      bonus(changes, candidate, worn, Stat.item_allskills, "pad_all_skills");
      skills(changes, candidate, worn, Stat.item_addclassskills);
      skills(changes, candidate, worn, Stat.item_singleskill);
      any |= changes.getChildren().size > 0;
    }
    if (any) {
      content.add(title("pad_delta"));
      for (Table changes : differences) content.add(changes).pad(4);
      content.row();
    }
    content.add(title(matches.isEmpty() ? "pad_no_match" : "pad_compare_close"))
        .colspan(matches.size() + 1).pad(10);
    content.pack();
    content.setTransform(true);
    float scale = Math.min(1f, Math.min(getWidth() / content.getWidth(), getHeight() / content.getHeight()));
    content.setScale(scale);
    content.setPosition((getWidth() - content.getWidth() * scale) / 2,
        (getHeight() - content.getHeight() * scale) / 2);
    content.setTouchable(Touchable.disabled);
    addActor(content);
    addListener(new ClickListener() {
      @Override public void clicked(InputEvent event, float x, float y) { remove(); }
    });
    addAction(new com.badlogic.gdx.scenes.scene2d.Action() {
      @Override public boolean act(float delta) {
        if (current.getAsBoolean() && data.equipmentRevision() == revision && data.contains(candidate)
            && candidate.location == Location.STORED && candidate.storeLoc == StoreLoc.INVENTORY
            && data.getCursor() == null && getWidth() == stage.getWidth() && getHeight() == stage.getHeight())
          return false;
        remove();
        return true;
      }
    });
  }

  static int delta(Item candidate, Item worn, short stat) {
    if (!candidate.isIdentified() || !worn.isIdentified()) return 0;
    StatRef a = candidate.attrs.get(stat);
    if (a == null) return 0;
    int value = a.asInt();
    StatRef b = worn.attrs.get(stat);
    return b == null ? 0 : value - b.asInt();
  }

  // Optional affixes are zero when absent. Keep skill and class parameters distinct.
  static int bonusDelta(Item candidate, Item worn, short stat, int parameter) {
    if (!candidate.isIdentified() || !worn.isIdentified()) return 0;
    StatRef a = candidate.attrs.aggregate().get(stat, parameter);
    int first = a == null ? 0 : a.asInt();
    StatRef b = worn.attrs.aggregate().get(stat, parameter);
    return first - (b == null ? 0 : b.asInt());
  }

  private static void bonus(Table table, Item candidate, Item worn, short stat, String key) {
    int change = bonusDelta(candidate, worn, stat, 0);
    if (change != 0) line(table, Riiablo.bundle.get(key), change);
  }

  private static void skills(Table table, Item candidate, Item worn, short stat) {
    if (!candidate.isIdentified() || !worn.isIdentified()) return;
    java.util.Set<Integer> parameters = new java.util.TreeSet<>();
    for (Item item : new Item[] {candidate, worn}) {
      for (StatRef ref : item.attrs.aggregate()) if (ref.id() == stat) parameters.add(ref.encodedParams());
    }
    for (int id : parameters) {
      int change = bonusDelta(candidate, worn, stat, id);
      if (change == 0) continue;
      String caption;
      if (stat == Stat.item_addclassskills) {
        if (id < 0 || id >= 7) continue;
        caption = Riiablo.string.lookup(com.riiablo.CharacterClass.get(id).name);
      } else {
        caption = com.riiablo.widget.SkillNameResolver.name(id);
      }
      if (!caption.isEmpty()) line(table, caption, change);
    }
  }

  private static void difference(Table table, Item candidate, Item worn, short stat, String key) {
    int change = delta(candidate, worn, stat);
    if (change == 0) return;
    String caption = stat == Stat.armorclass ? Riiablo.string.lookup(key) : Riiablo.bundle.get(key);
    line(table, caption, change);
  }

  private static void line(Table table, String caption, int change) {
    Label line = new Label(caption + " " + (change > 0 ? "+" : "") + change, Riiablo.fonts.font16);
    line.setColor(change > 0 ? Riiablo.colors.green : Riiablo.colors.red);
    table.add(line).row();
  }

  private static Actor title(String key) {
    Label label = new Label(Riiablo.bundle.get(key), Riiablo.fonts.font16, Align.center);
    label.setColor(Riiablo.colors.gold);
    return label;
  }

  private static Table details(Item item, AttributesUpdater updater) {
    item.details(updater); // Refresh the same identified properties as the regular inventory.
    return new ItemLabeler().updateLabel(item, new Table(), 0);
  }
}
