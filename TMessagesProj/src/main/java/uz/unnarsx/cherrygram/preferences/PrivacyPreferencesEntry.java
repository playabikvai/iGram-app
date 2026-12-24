/**
 * This is the source code of Cherrygram for Android.
 *
 * We do not and cannot prevent the use of our code,
 * but be respectful and credit the original author.
 *
 * Copyright github.com/arsLan4k1390, 2022-2026.
 *
 * Licensed under the GNU GPL v. 3 or later, with the additional terms
 * in ADDITIONAL_TERMS.md at the root of the repository.
 */

package uz.unnarsx.cherrygram.preferences;

import static org.telegram.messenger.LocaleController.getString;

import android.content.Intent;
import android.os.Build;
import android.provider.Settings;
import android.view.View;

import androidx.biometric.BiometricPrompt;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.R;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.UsersSelectActivity;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

import uz.unnarsx.cherrygram.core.CGBiometricPrompt;
import uz.unnarsx.cherrygram.core.CherrygramLogger;
import uz.unnarsx.cherrygram.core.configs.CherrygramCoreConfig;
import uz.unnarsx.cherrygram.core.configs.CherrygramPrivacyConfig;
import uz.unnarsx.cherrygram.core.firebase.FirebaseAnalyticsHelper;
import uz.unnarsx.cherrygram.core.helpers.AppRestartHelper;
import uz.unnarsx.cherrygram.core.helpers.DeeplinkHelper;
import uz.unnarsx.cherrygram.misc.Constants;
import uz.unnarsx.cherrygram.preferences.helpers.SettingsHelper;

public class PrivacyPreferencesEntry extends BaseCGPreferencesEntry {

    private final int hideArchiveFromChatsListRow = 1;
    private final int askBiometricsToOpenDialogsRow = 2;
    private final int askBiometricsToOpenChatsRow = 3;
    private final int askBiometricsToOpenSecretChatsRow = 4;
    private final int askBiometricsToOpenArchivedChatsRow = 5;

    private final int lockedChatsRow = 6;
    private final int requireBiometricsToDeleteChatsRow = 7;
    private final int allowSystemPinRow = 8;
    private final int testFingerprintRow = 9;

    private final int googleAnalyticsRow = 10;
    private final int deleteAccountRow = 11;

    private final int hideArchivedStoriesRow = 1390;

    // iGram Ghost Mode
    private final int ghostModeRow = 1700;
    private final int ghostReadsRow = 1701;
    private final int ghostTypingRow = 1702;
    private final int ghostOfflineRow = 1703;
    private final int ghostStoriesRow = 1704;
    private final int ghostReadOnReplyRow = 1705;
    private final int ghostOnlineDelayRow = 1706;
    private final int trashEnabledRow = 1710;
    private final int trashOpenRow = 1711;
    private final int trashMineRow = 1712;
    private final int trashGroupsRow = 1713;
    private final int trashDaysRow = 1714;
    private final int trashShowInChatRow = 1715;
    private final int ghostShakeRow = 1707;
    private final int ghostBackTapRow = 1708;
    private final int editHistoryRow = 1716;
    private final int guestChatsRow = 1720;
    private final int guestStartRow = 1721;

    private boolean expandedBiometricSection = false;

    private static final Set<String> BIOMETRIC_SECTION_SLUGS = Set.of(
            ""
    );

    @Override
    protected CharSequence getTitle() {
        FirebaseAnalyticsHelper.INSTANCE.trackEventWithEmptyBundle("privacy_preferences_screen");
        return getString(R.string.SettingsPrivacySecurity);
    }

    @Override
    protected String getKey() {
        return DeeplinkHelper.DeepLinksRepo.CG_Privacy;
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        // iGram Ghost Mode (per account)
        final int acc = currentAccount;
        items.add(UItem.asHeader(getString(R.string.IG_GhostMode)));
        items.add(SettingsHelper.asSwitchCG(ghostModeRow, getString(R.string.IG_GhostMode), getString(R.string.IG_GhostMode_Desc))
                .setChecked(ply.igram.ghost.IGramGhost.isEnabled(acc))
                .slug("ghostMode")
        );
        if (ply.igram.ghost.IGramGhost.isEnabled(acc)) {
            items.add(SettingsHelper.asSwitchCG(ghostReadsRow, getString(R.string.IG_GhostReads), getString(R.string.IG_GhostReads_Desc))
                    .setChecked(ply.igram.ghost.IGramGhost.get(acc, ply.igram.ghost.IGramGhost.READS)));
            items.add(SettingsHelper.asSwitchCG(ghostTypingRow, getString(R.string.IG_GhostTyping), getString(R.string.IG_GhostTyping_Desc))
                    .setChecked(ply.igram.ghost.IGramGhost.get(acc, ply.igram.ghost.IGramGhost.TYPING)));
            items.add(SettingsHelper.asSwitchCG(ghostOfflineRow, getString(R.string.IG_GhostOffline), getString(R.string.IG_GhostOffline_Desc))
                    .setChecked(ply.igram.ghost.IGramGhost.get(acc, ply.igram.ghost.IGramGhost.OFFLINE)));
            items.add(SettingsHelper.asSwitchCG(ghostStoriesRow, getString(R.string.IG_GhostStories), getString(R.string.IG_GhostStories_Desc))
                    .setChecked(ply.igram.ghost.IGramGhost.get(acc, ply.igram.ghost.IGramGhost.STORIES)));
            items.add(SettingsHelper.asSwitchCG(ghostReadOnReplyRow, getString(R.string.IG_GhostReadOnReply), getString(R.string.IG_GhostReadOnReply_Desc))
                    .setChecked(ply.igram.ghost.IGramGhost.get(acc, ply.igram.ghost.IGramGhost.READ_ON_REPLY)));
        }
        items.add(UItem.asButton(ghostOnlineDelayRow, R.drawable.msg_recent, getString(R.string.IG_GhostOnlineDelay), igramDelayText(ply.igram.ghost.IGramGhost.getOnlineDelay(acc))));
        items.add(SettingsHelper.asSwitchCG(ghostShakeRow, getString(R.string.IG_GhostShake), getString(R.string.IG_GhostShake_Desc))
                .setChecked(ply.igram.ghost.IGramShake.isShakeEnabled()));
        items.add(SettingsHelper.asSwitchCG(ghostBackTapRow, getString(R.string.IG_GhostBackTap), getString(R.string.IG_GhostBackTap_Desc))
                .setChecked(ply.igram.ghost.IGramShake.isBackTapEnabled()));
        items.add(UItem.asShadow(getString(R.string.IG_GhostInfo)));

        // iGram Trash (deleted messages, per account)
        items.add(UItem.asHeader(getString(R.string.IG_Trash)));
        items.add(SettingsHelper.asSwitchCG(trashEnabledRow, getString(R.string.IG_TrashKeep), getString(R.string.IG_TrashKeep_Desc))
                .setChecked(ply.igram.trash.IGramTrash.get(acc, ply.igram.trash.IGramTrash.ENABLED)));
        items.add(UItem.asButton(trashOpenRow, R.drawable.msg_delete, getString(R.string.IG_TrashOpen)));
        if (ply.igram.trash.IGramTrash.get(acc, ply.igram.trash.IGramTrash.ENABLED)) {
            items.add(SettingsHelper.asSwitchCG(trashMineRow, getString(R.string.IG_TrashMine), getString(R.string.IG_TrashMine_Desc))
                    .setChecked(ply.igram.trash.IGramTrash.get(acc, ply.igram.trash.IGramTrash.MINE)));
            items.add(SettingsHelper.asSwitchCG(trashGroupsRow, getString(R.string.IG_TrashGroups), getString(R.string.IG_TrashGroups_Desc))
                    .setChecked(ply.igram.trash.IGramTrash.get(acc, ply.igram.trash.IGramTrash.GROUPS)));
            items.add(SettingsHelper.asSwitchCG(trashShowInChatRow, getString(R.string.IG_TrashShowInChat), getString(R.string.IG_TrashShowInChat_Desc))
                    .setChecked(ply.igram.trash.IGramTrash.get(acc, ply.igram.trash.IGramTrash.SHOW_IN_CHAT)));
            items.add(UItem.asButton(trashDaysRow, R.drawable.msg_autodelete, getString(R.string.IG_TrashDays), igramDaysText(ply.igram.trash.IGramTrash.getDays(acc))));
        }
        items.add(SettingsHelper.asSwitchCG(editHistoryRow, getString(R.string.IG_EditHistoryKeep), getString(R.string.IG_EditHistoryKeep_Desc))
                .setChecked(ply.igram.trash.IGramEditHistory.isEnabled()));
        items.add(UItem.asShadow(getString(R.string.IG_TrashInfo)));

        // iGram Guest mode (per account)
        items.add(UItem.asHeader(getString(R.string.IG_GuestMode)));
        items.add(UItem.asButton(guestChatsRow, R.drawable.msg_discussion, getString(R.string.IG_GuestChats), String.valueOf(ply.igram.guest.IGramGuest.getAllowedCount(acc))));
        items.add(UItem.asButton(guestStartRow, R.drawable.msg_secret, getString(R.string.IG_GuestTurnOn)));
        items.add(UItem.asShadow(getString(R.string.IG_GuestInfo)));

        items.add(UItem.asHeader(getString(R.string.FilterChats)));
        if ((CherrygramCoreConfig.isStandalonePremiumBuild() || CherrygramCoreConfig.isDevBuild()) && (getUserConfig().clientUserId == 6578415824L || getUserConfig().clientUserId == Constants.Cherrygram_Owner)) {
            items.add(SettingsHelper.asSwitchCG(hideArchivedStoriesRow, "Скрыть архивированные истории", "Скрывает раздел архивированных историй в профиле")
                    .setChecked(CherrygramPrivacyConfig.INSTANCE.getHideArchivedStories())
            );
        }
        items.add(SettingsHelper.asSwitchCG(hideArchiveFromChatsListRow, getString(R.string.SP_HideArchive), getString(R.string.SP_HideArchive_Desc))
                .setChecked(CherrygramPrivacyConfig.INSTANCE.getHideArchiveFromChatsList())
                .slug("hideArchive")
        );
        if (getChatsPasswordHelper().checkBiometricAvailable()) {
            items.add(UItem.asShadow(null));
            items.add(
                    SettingsHelper.asExpandableSwitch(
                            askBiometricsToOpenDialogsRow,
                            R.drawable.msg_pin_code,
                            getString(R.string.Passcode),
                            getBiometricCountText()
                    )
                    .setChecked(
                            CherrygramPrivacyConfig.INSTANCE.getAskBiometricsToOpenChat() ||
                            CherrygramPrivacyConfig.INSTANCE.getAskBiometricsToOpenEncrypted() ||
                            CherrygramPrivacyConfig.INSTANCE.getAskBiometricsToOpenArchive()
                    )
                    .setCollapsed(!expandedBiometricSection)
                    .setClickCallback(v -> CGBiometricPrompt.prompt(getParentActivity(), () -> {
                        boolean newValue = !(
                                CherrygramPrivacyConfig.INSTANCE.getAskBiometricsToOpenChat() ||
                                CherrygramPrivacyConfig.INSTANCE.getAskBiometricsToOpenEncrypted() ||
                                CherrygramPrivacyConfig.INSTANCE.getAskBiometricsToOpenArchive()
                        );

                        CherrygramPrivacyConfig.INSTANCE.setAskBiometricsToOpenChat(newValue);
                        CherrygramPrivacyConfig.INSTANCE.setAskBiometricsToOpenEncrypted(newValue);
                        CherrygramPrivacyConfig.INSTANCE.setAskBiometricsToOpenArchive(newValue);

                        expandedBiometricSection = !expandedBiometricSection;
                        updateRows(true);
                    }))
                    .slug("passcodeLock")
            );
            if (expandedBiometricSection) {
                items.add(UItem.asRoundCheckbox(askBiometricsToOpenChatsRow, getString(R.string.FilterChats))
                        .setChecked(CherrygramPrivacyConfig.INSTANCE.getAskBiometricsToOpenChat())
                        .setPad(1)
                );

                items.add(UItem.asRoundCheckbox(askBiometricsToOpenSecretChatsRow, getString(R.string.SecretChat))
                        .setChecked(CherrygramPrivacyConfig.INSTANCE.getAskBiometricsToOpenEncrypted())
                        .setPad(1)
                );

                items.add(UItem.asRoundCheckbox(askBiometricsToOpenArchivedChatsRow, getString(R.string.ArchivedChats))
                        .setChecked(CherrygramPrivacyConfig.INSTANCE.getAskBiometricsToOpenArchive())
                        .setPad(1)
                );
            }

            items.add(UItem.asShadow(getString(R.string.SP_AskBioToOpenChats_Desc)));

            if (CherrygramPrivacyConfig.INSTANCE.getAskBiometricsToOpenChat()) {
                items.add(UItem.asButton(lockedChatsRow, R.drawable.msg_discussion, getString(R.string.SP_LockedChats), String.valueOf(getChatsPasswordHelper().getLockedChatsCount()))
                        .slug("lockedChats")
                );
            }
            items.add(SettingsHelper.asSwitchCG(requireBiometricsToDeleteChatsRow, getString(R.string.SP_AskPinBeforeDelete), getString(R.string.SP_AskPinBeforeDelete_Desc))
                    .setChecked(CherrygramPrivacyConfig.INSTANCE.getAskPasscodeBeforeDelete())
                    .slug("askPasscodeToDelete")
            );
            items.add(SettingsHelper.asSwitchCG(allowSystemPinRow, getString(R.string.SP_AllowUseSystemPasscode), getString(R.string.SP_AllowUseSystemPasscode_Desc))
                    .setChecked(CherrygramPrivacyConfig.INSTANCE.getAllowSystemPasscode())
                    .slug("useSystemPin")
            );
        }
        items.add(UItem.asButton(testFingerprintRow, R.drawable.fingerprint, getString(R.string.SP_TestFingerprint))
                .slug("testFingerprint")
        );
        items.add(UItem.asShadow(getString(R.string.SP_TestFingerprint_Desc)));

        items.add(UItem.asHeader(getString(R.string.LocalMiscellaneousCache)));
        /*items.add(SettingsHelper.asSwitchCG(googleAnalyticsRow, getString(R.string.SP_GoogleAnalytics), getString(R.string.SP_GoogleAnalytics_Desc))
                .setChecked(CherrygramPrivacyConfig.INSTANCE.getGoogleAnalytics())
        );*/

        UItem deleteAccountButton = UItem.asButton(
                deleteAccountRow,
                R.drawable.msg_delete,
                getString(R.string.SP_DeleteAccount)
        );
        deleteAccountButton.slug("deleteAccount");
        deleteAccountButton.red = true;
        items.add(deleteAccountButton);
        items.add(UItem.asShadow(null));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (ply.igram.guest.IGramGuest.isActive(currentAccount)) { // iGram Guest mode: no settings changes
            ply.igram.guest.IGramGuest.toastBlocked(getParentActivity());
            return;
        }
        if (item.id == ghostShakeRow) {
            final boolean value = !ply.igram.ghost.IGramShake.isShakeEnabled();
            ply.igram.ghost.IGramShake.setShakeEnabled(getParentActivity(), value);
            SettingsHelper.updateCheckState(view, value);
            return;
        }
        if (item.id == ghostBackTapRow) {
            final boolean value = !ply.igram.ghost.IGramShake.isBackTapEnabled();
            ply.igram.ghost.IGramShake.setBackTapEnabled(getParentActivity(), value);
            SettingsHelper.updateCheckState(view, value);
            return;
        }
        if (item.id == editHistoryRow) {
            final boolean value = !ply.igram.trash.IGramEditHistory.isEnabled();
            ply.igram.trash.IGramEditHistory.setEnabled(value);
            SettingsHelper.updateCheckState(view, value);
            return;
        }
        if (item.id == guestChatsRow) {
            igramPickGuestChats(view);
            return;
        }
        if (item.id == guestStartRow) {
            ply.igram.guest.IGramGuest.confirmEnter(this, () -> igramPickGuestChats(null));
            return;
        }
        if (item.id == ghostOnlineDelayRow) {
            final int[] options = ply.igram.ghost.IGramGhost.ONLINE_DELAY_OPTIONS;
            final CharSequence[] labels = new CharSequence[options.length];
            for (int i = 0; i < options.length; i++) labels[i] = igramDelayText(options[i]);
            new org.telegram.ui.ActionBar.AlertDialog.Builder(getParentActivity(), getResourceProvider())
                    .setTitle(getString(R.string.IG_GhostOnlineDelay))
                    .setItems(labels, (d, which) -> {
                        ply.igram.ghost.IGramGhost.setOnlineDelay(currentAccount, options[which]);
                        SettingsHelper.updateButtonValue(view, igramDelayText(options[which]).toString());
                    })
                    .show();
            return;
        }
        if (item.id == trashOpenRow) {
            presentFragment(new ply.igram.trash.IGramTrashActivity());
            return;
        }
        if (item.id == trashDaysRow) {
            final int[] options = ply.igram.trash.IGramTrash.DAYS_OPTIONS;
            final CharSequence[] labels = new CharSequence[options.length];
            for (int i = 0; i < options.length; i++) labels[i] = igramDaysText(options[i]);
            new org.telegram.ui.ActionBar.AlertDialog.Builder(getParentActivity(), getResourceProvider())
                    .setTitle(getString(R.string.IG_TrashDays))
                    .setItems(labels, (d, which) -> {
                        ply.igram.trash.IGramTrash.setDays(currentAccount, options[which]);
                        SettingsHelper.updateButtonValue(view, igramDaysText(options[which]).toString());
                    })
                    .show();
            return;
        }
        if (item.id == trashShowInChatRow) {
            final boolean value = !ply.igram.trash.IGramTrash.get(currentAccount, ply.igram.trash.IGramTrash.SHOW_IN_CHAT);
            ply.igram.trash.IGramTrash.set(currentAccount, ply.igram.trash.IGramTrash.SHOW_IN_CHAT, value);
            SettingsHelper.updateCheckState(view, value);
            return;
        }
        if (item.id >= trashEnabledRow && item.id <= trashGroupsRow) {
            final String option = item.id == trashEnabledRow ? ply.igram.trash.IGramTrash.ENABLED
                    : item.id == trashMineRow ? ply.igram.trash.IGramTrash.MINE : ply.igram.trash.IGramTrash.GROUPS;
            final boolean value = !ply.igram.trash.IGramTrash.get(currentAccount, option);
            ply.igram.trash.IGramTrash.set(currentAccount, option, value);
            SettingsHelper.updateCheckState(view, value);
            if (item.id == trashEnabledRow) {
                updateRows(true);
            }
            return;
        }
        if (item.id >= ghostModeRow && item.id <= ghostReadOnReplyRow) {
            final String option;
            if (item.id == ghostModeRow) option = ply.igram.ghost.IGramGhost.ENABLED;
            else if (item.id == ghostReadsRow) option = ply.igram.ghost.IGramGhost.READS;
            else if (item.id == ghostTypingRow) option = ply.igram.ghost.IGramGhost.TYPING;
            else if (item.id == ghostOfflineRow) option = ply.igram.ghost.IGramGhost.OFFLINE;
            else if (item.id == ghostStoriesRow) option = ply.igram.ghost.IGramGhost.STORIES;
            else option = ply.igram.ghost.IGramGhost.READ_ON_REPLY;
            final boolean value = !ply.igram.ghost.IGramGhost.get(currentAccount, option);
            ply.igram.ghost.IGramGhost.set(currentAccount, option, value);
            SettingsHelper.updateCheckState(view, value);
            if (item.id == ghostModeRow) {
                updateRows(true);
            }
            return;
        }
        if (item.id == hideArchiveFromChatsListRow) {
            CherrygramPrivacyConfig.INSTANCE.setHideArchiveFromChatsList(!CherrygramPrivacyConfig.INSTANCE.getHideArchiveFromChatsList());
            SettingsHelper.updateCheckState(view, CherrygramPrivacyConfig.INSTANCE.getHideArchiveFromChatsList());

            CherrygramPrivacyConfig.INSTANCE.setAskBiometricsToOpenArchive(getChatsPasswordHelper().checkBiometricAvailable());
            updateRows(true);

            showRestartBulletin();
        } else if (item.id == askBiometricsToOpenDialogsRow) {
            expandedBiometricSection = !expandedBiometricSection;
            item.collapsed = !item.collapsed;

            updateRows(true);
        } else if (item.id == askBiometricsToOpenChatsRow) {
            CGBiometricPrompt.prompt(getParentActivity(), () -> {
                CherrygramPrivacyConfig.INSTANCE.setAskBiometricsToOpenChat(!CherrygramPrivacyConfig.INSTANCE.getAskBiometricsToOpenChat());
                SettingsHelper.updateCheckState(view, CherrygramPrivacyConfig.INSTANCE.getAskBiometricsToOpenChat());

                updateRows(true);
            });
        } else if (item.id == askBiometricsToOpenSecretChatsRow) {
            CGBiometricPrompt.prompt(getParentActivity(), () -> {
                CherrygramPrivacyConfig.INSTANCE.setAskBiometricsToOpenEncrypted(!CherrygramPrivacyConfig.INSTANCE.getAskBiometricsToOpenEncrypted());
                SettingsHelper.updateCheckState(view, CherrygramPrivacyConfig.INSTANCE.getAskBiometricsToOpenEncrypted());

                updateRows(true);
            });
        } else if (item.id == askBiometricsToOpenArchivedChatsRow) {
            CGBiometricPrompt.prompt(getParentActivity(), () -> {
                CherrygramPrivacyConfig.INSTANCE.setAskBiometricsToOpenArchive(!CherrygramPrivacyConfig.INSTANCE.getAskBiometricsToOpenArchive());
                SettingsHelper.updateCheckState(view, CherrygramPrivacyConfig.INSTANCE.getAskBiometricsToOpenArchive());

                updateRows(true);
            });
        } else if (item.id == lockedChatsRow) {
            CGBiometricPrompt.prompt(getParentActivity(), () -> createUsersSelectActivity(view));
        } else if (item.id == requireBiometricsToDeleteChatsRow) {
            CherrygramPrivacyConfig.INSTANCE.setAskPasscodeBeforeDelete(!CherrygramPrivacyConfig.INSTANCE.getAskPasscodeBeforeDelete());
            SettingsHelper.updateCheckState(view, CherrygramPrivacyConfig.INSTANCE.getAskPasscodeBeforeDelete());
        } else if (item.id == allowSystemPinRow) {
            CherrygramPrivacyConfig.INSTANCE.setAllowSystemPasscode(!CherrygramPrivacyConfig.INSTANCE.getAllowSystemPasscode());
            SettingsHelper.updateCheckState(view, CherrygramPrivacyConfig.INSTANCE.getAllowSystemPasscode());
        } else if (item.id == testFingerprintRow) {
            testFingerprint();
        } else if (item.id == googleAnalyticsRow) {
            CherrygramPrivacyConfig.INSTANCE.setGoogleAnalytics(!CherrygramPrivacyConfig.INSTANCE.getGoogleAnalytics());
            SettingsHelper.updateCheckState(view, CherrygramPrivacyConfig.INSTANCE.getGoogleAnalytics());

            FirebaseAnalyticsHelper.INSTANCE.onPrivacyConfigChanged(CherrygramPrivacyConfig.INSTANCE.getGoogleAnalytics());
        } else if (item.id == deleteAccountRow) {
            if (getChatsPasswordHelper().checkBiometricAvailable()) {
                CGBiometricPrompt.prompt(getParentActivity(), () -> DeleteAccountDialog.showDeleteAccountDialog(this));
            } else {
                DeleteAccountDialog.showDeleteAccountDialog(this);
            }
        } else if (item.id == hideArchivedStoriesRow) {
            CherrygramPrivacyConfig.INSTANCE.setHideArchivedStories(!CherrygramPrivacyConfig.INSTANCE.getHideArchivedStories());
            SettingsHelper.updateCheckState(view, CherrygramPrivacyConfig.INSTANCE.getHideArchivedStories());

            showRestartBulletin();
        }
    }

    @Override
    public void scrollToRow(String slug, Runnable unknown) {
        boolean needsExpand = false;
        if (BIOMETRIC_SECTION_SLUGS.contains(slug) && !expandedBiometricSection) {
            expandedBiometricSection = true;
            needsExpand = true;
        }
        if (needsExpand) {
            updateRows(true);
        }
        super.scrollToRow(slug, unknown);
    }

    private static CharSequence igramDelayText(int seconds) {
        return seconds == 0 ? getString(R.string.IG_Off) : org.telegram.messenger.LocaleController.formatPluralString("Seconds", seconds);
    }

    private static CharSequence igramDaysText(int days) {
        return org.telegram.messenger.LocaleController.formatPluralString("Days", days);
    }

    private String getBiometricCountText() {
        int count = 0;

        if (CherrygramPrivacyConfig.INSTANCE.getAskBiometricsToOpenChat()) count++;
        if (CherrygramPrivacyConfig.INSTANCE.getAskBiometricsToOpenEncrypted()) count++;
        if (CherrygramPrivacyConfig.INSTANCE.getAskBiometricsToOpenArchive()) count++;

        return count + "/3";
    }

    private void createUsersSelectActivity(View view) {
        AndroidUtilities.runOnUIThread(() -> {
            UsersSelectActivity activity = getUsersSelectActivity();
            activity.setDelegate((ids, type) -> {
                Set<Long> chatIds = new HashSet<>(ids);

                Set<String> lockedChats = new HashSet<>(getChatsPasswordHelper().getArrayList(getChatsPasswordHelper().getPasscodeArray()));

                CherrygramLogger.d(() -> "old locked chats array: " + lockedChats);

                lockedChats.clear();

                if (!chatIds.isEmpty()) {
                    for (Long id : chatIds) {
                        if (DialogObject.isUserDialog(id) || DialogObject.isChatDialog(id)) {
                            lockedChats.add(String.valueOf(id));
                        }
                    }
                }

                getChatsPasswordHelper().saveArrayList(
                        new ArrayList<>(lockedChats),
                        getChatsPasswordHelper().getPasscodeArray()
                );

                CherrygramLogger.d(() -> "new locked chats array: " + lockedChats);

                SettingsHelper.updateButtonValue(view, String.valueOf(getChatsPasswordHelper().getLockedChatsCount()));
            });

            presentFragment(activity);
        }, 300);
    }

    /** iGram Guest mode: pick the chats a guest may see. */
    private void igramPickGuestChats(View view) {
        final UsersSelectActivity activity = new UsersSelectActivity(true, ply.igram.guest.IGramGuest.getAllowed(currentAccount), 0).asIGramGuestChats();
        activity.setDelegate((ids, flags) -> {
            final ArrayList<Long> allowed = new ArrayList<>();
            if (ids != null) {
                for (Long id : ids) {
                    if (id != null && (DialogObject.isUserDialog(id) || DialogObject.isChatDialog(id))) {
                        allowed.add(id);
                    }
                }
            }
            ply.igram.guest.IGramGuest.setAllowed(currentAccount, allowed);
            if (view != null) {
                SettingsHelper.updateButtonValue(view, String.valueOf(allowed.size()));
            } else {
                updateRows(true);
            }
        });
        presentFragment(activity);
    }

    private UsersSelectActivity getUsersSelectActivity() {
        ArrayList<Long> chatsList = new ArrayList<>();
        ArrayList<String> lockedChatIds = getChatsPasswordHelper().getArrayList(getChatsPasswordHelper().getPasscodeArray());

        for (String chatIdStr : lockedChatIds) {
            long chatId = Long.parseLong(chatIdStr);

            TLRPC.User user = getMessagesController().getUser(chatId);
            TLRPC.Chat chat = getMessagesController().getChat(-chatId);

            if (user != null) {
                chatsList.add(user.id);
            } else if (chat != null) {
                chatsList.add(-chat.id);
            }
        }

        UsersSelectActivity activity = new UsersSelectActivity(true, chatsList, 0);
        activity.asLockedChats();
        return activity;
    }

    private void testFingerprint() {
        CGBiometricPrompt.fixFingerprint(getParentActivity(), new CGBiometricPrompt.CGBiometricListener() {
            @Override
            public void onSuccess(BiometricPrompt.AuthenticationResult result) {
                handle();
            }

            @Override
            public void onFailed() {
                // showError(0);
            }

            @Override
            public void onError(int error, CharSequence msg) {
                showError(error);
            }

            private void handle() {
                CGBiometricPrompt.cancelPendingAuthentications();
                CGBiometricPrompt.reloadFingerprintState();

                if (listView != null && listView.adapter != null) updateRows(true);

                if (CGBiometricPrompt.hasFingerprintCached()) {
                    AndroidUtilities.runOnUIThread(() ->
                            BulletinFactory.of(PrivacyPreferencesEntry.this)
                                    .createSimpleBulletin(
                                            R.raw.chats_infotip,
                                            getString(R.string.SP_BiometricUnavailable_Test_Fixed),
                                            getString(R.string.CG_RestartToApply),
                                            getString(R.string.OK),
                                            () -> AppRestartHelper.restartApp(getContext())
                                    ).show(),
                            300
                    );
                } else {
                    showError(0);
                }
            }

            private void showError(int error) {
                String title = getString(R.string.CG_AppCrashed) + (error == 0 ? "" : " (e" + error + ")");

                BulletinFactory.of(PrivacyPreferencesEntry.this).createSimpleBulletin(
                        R.raw.chats_infotip,
                        title,
                        getString(R.string.SP_BiometricUnavailable_Test_Wrong_Desc),
                        getString(R.string.Settings),
                        this::openFingerprintSettings
                ).show();
            }

            private void openFingerprintSettings() {
                Intent fallbackIntent = new Intent(Settings.ACTION_SECURITY_SETTINGS);

                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        Intent fingerprintIntent = new Intent(Settings.ACTION_FINGERPRINT_ENROLL);
                        fingerprintIntent.setPackage("com.android.settings");

                        if (fingerprintIntent.resolveActivity(getContext().getPackageManager()) != null) {
                            getContext().startActivity(fingerprintIntent);
                            return;
                        }
                    }
                    getContext().startActivity(fallbackIntent);
                } catch (SecurityException e) {
                    CherrygramLogger.e(e);
                    getContext().startActivity(fallbackIntent);
                } catch (Exception e) {
                    CherrygramLogger.e(e);
                }
            }
        });
    }

}