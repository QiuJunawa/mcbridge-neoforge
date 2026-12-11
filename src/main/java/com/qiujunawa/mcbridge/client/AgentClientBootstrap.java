package com.qiujunawa.mcbridge.client;

import com.qiujunawa.mcbridge.agent.AgentRuntime;
import com.qiujunawa.mcbridge.agent.tool.CmdTools;
import com.qiujunawa.mcbridge.agent.tool.FileSystemTools;
import com.qiujunawa.mcbridge.agent.tool.GameTools;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;

/** Registers client-side agent tools once the physical client is ready. */
@EventBusSubscriber(modid = "mcbridge", value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class AgentClientBootstrap {

    private AgentClientBootstrap() {
    }

    @SubscribeEvent
    public static void onClientSetup(FMLClientSetupEvent event) {
        FileSystemTools.register(AgentRuntime.get().tools());
        CmdTools.register(AgentRuntime.get().tools());
        GameTools.register(AgentRuntime.get().tools());
    }
}
