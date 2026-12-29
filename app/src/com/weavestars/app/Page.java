package com.weavestars.app;

import android.app.Activity;
import android.view.View;

/** Contract for the dock pages and the settings screen. */
public interface Page {
    View view();
    void onShow();
    void onAction();

    /**
     * Height of the floating top bar. The page's scrolling content starts
     * below it but is allowed to travel up underneath it, where the bar's
     * live blur picks it up — so the inset belongs on the scroll *content*
     * (with clipToPadding off), never on the page root.
     */
    void setTopInset(int px);

    /** Real navigation-bar inset arrived or changed; refresh bottom clearance. */
    default void onNavInsetChanged() {}

    /** Services the shell exposes to its pages. */
    interface Host {
        Activity activity();
        Theme theme();
        void toast(String s);
        void openChat(String convId);
        void openGroupChat(String gid);
        void newConversation();
        /** Top-right + on 消息: choose a plain chat or create a group. */
        void newMenu();
        /** The compose screen for 说说 (the feed's + button). */
        void openPublish();
        /** Her replies inbox — moved into 动态 › 空间动态's own toolbar. */
        void openReplies();
        /** The feed is a level of its own: the dock hides while it is open. */
        void setDockVisible(boolean visible);
        /** Off while a page owns the screen: swiping must not change tabs. */
        void setPagerEnabled(boolean enabled);
        /** The feed brings its own bar: the app header steps aside. */
        void setHeaderVisible(boolean visible);
        /**
         * 设置页同方案：二级页直接共享顶栏——栏不动，只换标题和下面那行小字。
         * {@code title == null} 恢复成当前 tab 的正常标题。
         */
        void setHeaderText(String title, String sub, boolean animate);
        /**
         * 同标题也强制播淡入淡出：空间动态从 bot 三级页返回后再次进入时
         * 顶栏已经是「空间动态」，不强制的话会被 same 判断跳过动画。
         */
        void setHeaderText(String title, String sub, boolean animate,
                           boolean force);
        /**
         * 右上角那个「她的回应」消息入口。空间动态需要它；今日心情是安静
         * 看心情的页，共享顶栏但要把这个图标收起来。
         */
        void setHeaderReplyVisible(boolean visible);
        void reloadTheme();
        void updateSub();
        void openProfile();
        /** Open the settings screen from the avatar menu's bottom-right. */
        void openSettings();
        void openLanxiSettings();
        /** A screen of its own for 编辑资料 — not the settings shell. */
        void openEditProfile();
        /** 编辑资料 (资料 › 其他) for one conversation, from a page's card. */
        void openBotEdit(String convId);
        /** Jump the settings tree to one leaf (资料 › 我的资料 = 0, 1). */
        void openSettingsTarget(int group, int item);
        /** 设置 › 织星bot: open the 织星bot hub, back returns to 设置 › 通用. */
        void openBotHubFromSettings();
        /** Leave 编辑资料 and land back on the page it was opened from. */
        void closeEdit();
        void pickAvatar();
        /** Pick the phone owner's own photo (shown on their chat bubbles). */
        void pickUserAvatar();
        /** Pick a photo for one conversation's 角色 (资料 › 其他). */
        void pickBotAvatarFor(String convId);
        void pickAsset();
        /** Pick the backdrop photo for the top half of the profile drawer. */
        void pickDrawerCover();
        /** Pick a short silent video as the drawer's cover instead. */
        void pickDrawerCoverVideo();
        /** 展示页: one sheet, photos and clips together. */
        void pickDrawerShow();
        /** 展示页: a picture for the band under the header. */
        void pickDrawerShowImage();
        /** 展示页: a muted clip for the band. */
        void pickDrawerShowVideo();
        /** Back to the plain theme gradient in the band. */
        void clearDrawerShow();
        /** Remove the drawer backdrop and fall back to the themed header. */
        void clearDrawerCover();
        /** Pick a photo to sit behind her on the drawer's stage. */
        void pickStageBg();
        /** Drop the stage photo and fall back to the frosted card. */
        void clearStageBg();
        /** Pick a local photo and apply it as the global wallpaper/theme. */
        void pickBackground();
        /** Remove the photo wallpaper and the colours derived from it. */
        void clearBackground();
        /** Crop a photo to the 日记 card's ratio and use it as its skin. */
        void pickDiaryCardBg();
        /** Drop the custom 日记 card photo and go back to slot 0. */
        void clearDiaryCardBg();
        /** Same single exit path as a dock tap: back to the level-1 menu. */
        void backToLevelOne();
        /**
         * The settings screen has one shared title bar; pages only tell it what
         * to say. {@code animate} cross-fades the title instead of swapping it.
         */
        void setSettingsTitle(String title, String sub, boolean animate);
        /** A new 角色 reply was just filed: refresh the top-bar unread dot. */
        void replyChanged();
        /**
         * This screen just caused one of her lines (a 说说 reply to a like or
         * a comment). The badge is raised immediately instead of waiting for
         * the server round-trip to confirm it — a silent failure there used to
         * leave 评论 without any visible notice at all.
         */
        void replyArrived();
        /**
         * The 空间消息 list is on screen: everything up to this id is read, so
         * the badge can drop to zero without a second clock comparison.
         */
        void markRepliesRead(String newestId);
    }
}
