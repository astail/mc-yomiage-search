package io.github.astail.yomiagesearch;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.util.List;

/**
 * 検索結果を並べるチェスト型 GUI。クリックしたアイテムを自分のインベントリに入れる。
 *
 * <p>アイテム名はクライアントが自分の言語で表示するので、サーバー側では名前を付けない。
 * GUI 上のアイテム自体は動かせない（クリックはすべてキャンセルし、複製を渡す）。</p>
 */
final class SearchGui implements InventoryHolder {

    static final int SIZE = 54;

    private final Inventory inventory;

    private SearchGui(String query, List<Material> results) {
        String title = query.length() > 20 ? query.substring(0, 20) + "…" : query;
        this.inventory = Bukkit.createInventory(this, SIZE, Component.text("音声検索: " + title));
        for (int i = 0; i < results.size() && i < SIZE; i++) {
            inventory.setItem(i, ItemStack.of(results.get(i)));
        }
    }

    static void open(Player player, String query, List<Material> results) {
        player.openInventory(new SearchGui(query, results).inventory);
    }

    /** GUI 上段のスロットがクリックされたとき。左クリックで 1 個、シフトクリックで 1 スタック。 */
    void handleClick(Player player, int slot, ClickType click, boolean requireCreative) {
        ItemStack item = inventory.getItem(slot);
        if (item == null || item.isEmpty()) {
            return;
        }
        if (requireCreative && player.getGameMode() != GameMode.CREATIVE) {
            player.sendMessage(YomiageSearchPlugin.error("アイテムを受け取れるのはクリエイティブモードのときだけです。"));
            return;
        }
        ItemStack give = item.clone();
        give.setAmount(click.isShiftClick() ? give.getMaxStackSize() : 1);
        player.getInventory().addItem(give).values()
                .forEach(rest -> player.sendMessage(YomiageSearchPlugin.error("インベントリがいっぱいです。")));
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }
}
