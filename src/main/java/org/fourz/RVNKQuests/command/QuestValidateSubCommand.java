package org.fourz.RVNKQuests.command;

import org.bukkit.ChatColor;
import org.bukkit.command.CommandSender;
import org.fourz.RVNKQuests.RVNKQuests;
import org.fourz.RVNKQuests.validate.QuestFinding;
import org.fourz.RVNKQuests.validate.QuestStructureChecks;
import org.fourz.RVNKQuests.validate.QuestValidationService;
import org.fourz.RVNKQuests.quest.Quest;
import org.fourz.RVNKQuests.quest.QuestState;
import org.bukkit.event.Listener;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Handles the /quest validate command to validate quest configurations.
 * Extends BaseSubCommand to provide standardized subcommand functionality.
 */
public class QuestValidateSubCommand extends BaseSubCommand {

    public QuestValidateSubCommand(RVNKQuests plugin) {
        super(plugin, "validate", "Validate all quest configurations", 
              "/quest validate", "rvnkquests.admin.validate", false);
    }

    @Override
    protected boolean executeSubCommand(CommandSender sender, String[] args) {
        sendInfoMessage(sender, "Validating all quests...");
        
        try {
            boolean allValid = validateAllQuests(sender);
            
            if (allValid) {
                sendSuccessMessage(sender, "All quests validated successfully!");
            } else {
                sendErrorMessage(sender, "Some quests failed validation. Check the server logs for details.");
            }
            
            logger.info("Quest validation performed by " + sender.getName() + " - Result: " + (allValid ? "Valid" : "Invalid"));
        } catch (Exception e) {
            logger.error("Error during quest validation", e);
            sendErrorMessage(sender, "Error validating quests: " + e.getMessage());
        }
        
        return true;
    }

    @Override
    protected List<String> getTabCompletionOptions(CommandSender sender, String[] args) {
        return Collections.emptyList();
    }

    @Override
    public boolean hasPermission(CommandSender sender) {
        return sender.hasPermission("rvnkquests.admin.validate") || sender.isOp();
    }
    
    private boolean validateAllQuests(CommandSender sender) {
        boolean allValid = true;
        List<Quest> quests = plugin.getQuestManager().getAllQuests();
        
        sender.sendMessage(ChatColor.YELLOW + "Found " + quests.size() + " quests to validate...");
        
        for (Quest quest : quests) {
            try {
                List<QuestFinding> findings = new ArrayList<>();
                boolean questValid = validateQuest(quest, findings);
                
                String statusColor = questValid ? ChatColor.GREEN.toString() : ChatColor.RED.toString();
                String status = questValid ? "VALID" : "INVALID";
                
                sender.sendMessage(
                    statusColor + "[" + status + "] " +
                    ChatColor.YELLOW + quest.getName() + 
                    ChatColor.GRAY + " (" + quest.getId() + ")"
                );
                
                // #2887: the same findings as POST /quests/validate (quick depth). OK lines are left out.
                findings.removeIf(f -> f.severity() == QuestFinding.Severity.OK);
                QuestPreflightSubCommand.print(this, sender, findings);

                if (!questValid) {
                    allValid = false;
                }
            } catch (Exception e) {
                logger.error("Exception validating quest: " + quest.getId(), e);
                sender.sendMessage(ChatColor.RED + "[ERROR] " + 
                    ChatColor.YELLOW + quest.getName() + 
                    ChatColor.GRAY + " (" + quest.getId() + "): " + e.getMessage());
                allValid = false;
            }
        }
        
        return allValid;
    }
    
    private boolean validateQuest(Quest quest, List<QuestFinding> findings) {
    logger.debug("Validating quest: " + quest.getId());
        boolean valid = true;
        
        // Basic validation
        if (quest.getId() == null || quest.getId().isEmpty()) {
            logger.warning("Quest has null or empty ID");
            valid = false;
        }
        
        if (quest.getName() == null || quest.getName().isEmpty()) {
            logger.warning("Quest has null or empty name: " + quest.getId());
            valid = false;
        }
        
        // Check for invalid state-name references (typo'd states silently soft-lock quests)
        if (quest instanceof org.fourz.RVNKQuests.quest.DataDrivenQuest ddq) {
            for (String issue : ddq.validateStateNames()) {
                logger.warning(quest.getId() + " invalid state reference: " + issue);
                valid = false;
            }
            // Components whose constructors threw at initialize() — their states are
            // running with fewer listeners than the state_mapping declares (#1424)
            for (var failure : ddq.getComponentFailures().entrySet()) {
                logger.warning(quest.getId() + " component '" + failure.getKey()
                    + "' failed construction: " + failure.getValue());
                valid = false;
            }
            // notify / on_advance / once problems (#2266-#2268). Each falls back to the old
            // behaviour, so they warn without failing the quest.
            for (String issue : ddq.getEngineKeyProblems()) {
                logger.warning(quest.getId() + ": " + issue);
            }
            // #2887: the definition checks of the shared service - keys against the schema, state
            // mapping, a path to COMPLETED, prerequisites, rewards. A blocker makes the quest INVALID.
            // No component is built again here: initialize() already built them (see above).
            findings.addAll(QuestStructureChecks.check(ddq.getDefinition(),
                new QuestValidationService(plugin).serverLookups()));
            if (!QuestStructureChecks.isValid(findings)) {
                valid = false;
            }
        }

        // Check listener creation for each state
        int totalListeners = 0;
        for (QuestState state : QuestState.values()) {
            try {
                List<Listener> listeners = quest.createListenersForState(state);
                if (listeners == null) {
                    logger.warning(quest.getId() + " returned null listeners for state: " + state);
                    valid = false;
                } else {
                    totalListeners += listeners.size();
                }
            } catch (Exception e) {
                logger.error("Error creating listeners for quest " + quest.getId() + " state " + state, e);
                valid = false;
            }
        }
        if (totalListeners == 0) {
            logger.warning(quest.getId() + " has zero registered listeners across all states - triggers/objectives will not fire");
            valid = false;
        }
        
    logger.debug("Quest validation result for " + quest.getId() + ": " + (valid ? "Valid" : "Invalid"));
        return valid;
    }
}
