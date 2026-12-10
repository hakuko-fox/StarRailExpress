/*
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package org.agmas.noellesroles.content.item;

import io.wifi.starrailexpress.content.item.ChargeableThrowableItem;
import io.wifi.starrailexpress.api.data.RoleData;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.agmas.noellesroles.content.entity.FlashGrenadeEntity;
import org.agmas.noellesroles.role_data.vtuber.HakukoFoxRoleData;
import org.agmas.noellesroles.init.ModEntities;

/**
 * 闪光弹物品
 * - 按住右键拉栓蓄力，松手投掷，蓄得越久扔得越远
 * - 落地时使半径6格内有闪光弹的玩家获得试炼之兆效果3秒
 * - 落地时播放FIRE_EXTINGUISH（火熄灭）声音
 */
public class FlashGrenadeItem extends ChargeableThrowableItem {

    public FlashGrenadeItem(Properties settings) {
        super(settings);
    }

    @Override
    protected boolean canStartCharging(Level world, Player user, ItemStack stack, InteractionHand hand) {
        var role = RoleData.getOptional(HakukoFoxRoleData.class, user).orElse(null);
        if (role != null && role.isBeastFormActive()) {
            user.displayClientMessage(Component.translatable("skill.noellesroles.hakukofox.no_weapon"), true);
            return false;
        }
        return true;
    }

    @Override
    protected float getFullChargeSpeed(ItemStack stack, LivingEntity user) {
        return 0.5F;
    }

    @Override
    protected void onThrow(Level world, LivingEntity user, ItemStack stack, float velocity) {
        FlashGrenadeEntity flashGrenade = new FlashGrenadeEntity(ModEntities.FLASH_GRENADE, world);
        flashGrenade.setOwner(user);
        flashGrenade.setPosRaw(user.getX(), user.getEyeY() - 0.1, user.getZ());
        flashGrenade.shootFromRotation(user, user.getXRot(), user.getYRot(), 0.0F, velocity, 1.0F);
        world.addFreshEntity(flashGrenade);
    }
}
