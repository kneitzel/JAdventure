package org.jadv.client.authoring;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.font.FontRenderContext;
import org.jadv.client.workspace.tools.ToolPaint;
import org.jadv.client.workspace.tools.Tools;

import static org.lwjgl.sdl.SDLClipboard.SDL_GetClipboardText;
import static org.lwjgl.sdl.SDLClipboard.SDL_SetClipboardText;
import static org.lwjgl.sdl.SDLKeycode.*;

/** Multiline source text, selection and scrolling for one project tab. */
final class EditorDefinitionText {
    private static final Font FONT=new Font(Font.MONOSPACED,Font.PLAIN,14);
    private static final double CELL=FONT.getStringBounds("m",new FontRenderContext(null,true,true)).getWidth();
    private static final int LINE=20;
    private static final int GUTTER=49;
    private static final Color GUTTER_COLOR=new Color(0x122934);
    private static final Color CARET_LINE=new Color(0x203b43);
    private static final Color SELECTION=new Color(0x355d64);
    private String value;
    private int caret,anchor,top,left;
    private int visibleLines=1,visibleColumns=1;
    private String preedit="";

    /** @param value initial text from the checked document */
    EditorDefinitionText(String value) { this.value=value; }

    /** @return current raw text, including an incomplete edit */
    String value() { return value; }

    /** @param next replacement supplied by a document history operation */
    void reset(String next) {
        value=next;
        caret=Math.min(caret,value.length());
        if (caret>0 && caret<value.length() && Character.isLowSurrogate(value.charAt(caret))) caret--;
        anchor=caret;
        preedit="";
        reveal();
    }

    /** @param text provisional input, visible without changing the manuscript */
    void editing(String text) { preedit=text; }

    /** @return whether the input method still owns the next key */
    boolean composing() { return !preedit.isEmpty(); }

    /** @param text committed text or paste @return whether the draft changed */
    boolean insert(String text) {
        preedit="";
        if (text==null || text.isEmpty()) return false;
        String normalized=text.replace("\r\n","\n").replace('\r','\n');
        return replace(Math.min(anchor,caret),Math.max(anchor,caret),normalized);
    }

    /** @param key SDL key code @param modifiers SDL modifier bits @return whether the draft changed */
    boolean key(int key,int modifiers) {
        if (composing()) return false;
        if (shortcut(modifiers)) {
            return switch (key) {
                case SDLK_A -> {
                    anchor=0;
                    caret=value.length();
                    reveal();
                    yield false;
                }
                case SDLK_C,SDLK_X -> {
                    int start=Math.min(anchor,caret);
                    int end=Math.max(anchor,caret);
                    yield start!=end && SDL_SetClipboardText(value.substring(start,end))
                            && key==SDLK_X && replace(start,end,"");
                }
                case SDLK_V -> insert(SDL_GetClipboardText());
                default -> false;
            };
        }
        boolean extend=(modifiers&SDL_KMOD_SHIFT)!=0;
        if (key==SDLK_BACKSPACE || key==SDLK_DELETE) {
            if (anchor!=caret) return replace(Math.min(anchor,caret),Math.max(anchor,caret),"");
            if (key==SDLK_BACKSPACE && caret>0) return replace(value.offsetByCodePoints(caret,-1),caret,"");
            if (key==SDLK_DELETE && caret<value.length()) return replace(caret,value.offsetByCodePoints(caret,1),"");
            return false;
        }
        if (key==SDLK_RETURN || key==SDLK_KP_ENTER) return insert("\n");
        if (key==SDLK_TAB) return insert("  ");
        var rows=lines();
        var position=position(rows,caret);
        int next=switch (key) {
            case SDLK_LEFT -> caret>0?value.offsetByCodePoints(caret,-1):caret;
            case SDLK_RIGHT -> caret<value.length()?value.offsetByCodePoints(caret,1):caret;
            case SDLK_HOME -> position.start();
            case SDLK_END -> position.start()+rows[position.line()].length();
            case SDLK_UP -> offset(rows,position.line()-1,position.column());
            case SDLK_DOWN -> offset(rows,position.line()+1,position.column());
            case SDLK_PAGEUP -> offset(rows,position.line()-visibleLines,position.column());
            case SDLK_PAGEDOWN -> offset(rows,position.line()+visibleLines,position.column());
            default -> -1;
        };
        if (next<0) return false;
        if (!extend) anchor=next;
        caret=next;
        reveal();
        return false;
    }

    /** @param modifiers SDL modifier bits @return whether a common editing accelerator is held */
    static boolean shortcut(int modifiers) {
        return (modifiers&(SDL_KMOD_CTRL|SDL_KMOD_GUI))!=0 && (modifiers&(SDL_KMOD_ALT|SDL_KMOD_MODE))==0;
    }

    /** @param box document viewport @param x pointer column @param y pointer row @param extend preserve selection origin */
    void pointer(Tools.Box box,int x,int y,boolean extend) {
        var rows=lines();
        int line=top+Math.floorDiv(y-box.y(),LINE);
        int column=left+(int)Math.round((x-box.x()-GUTTER)/CELL);
        caret=offset(rows,line,column);
        if (!extend) anchor=caret;
        reveal();
    }

    /** @param delta signed number of lines to scroll */
    void scroll(int delta) { top=clamp(top+delta,0,Math.max(0,lines().length-visibleLines)); }

    /** @param graphics shared overlay @param box document viewport @param focused whether to paint the caret */
    void draw(Graphics2D graphics,Tools.Box box,boolean focused) {
        visibleLines=Math.max(1,box.height()/LINE);
        visibleColumns=Math.max(1,(int)((box.width()-GUTTER)/CELL));
        var rows=lines();
        top=clamp(top,0,Math.max(0,rows.length-visibleLines));
        var pos=position(rows,caret);
        var previous=graphics.getClip();
        graphics.clipRect(box.x(),box.y(),box.width(),box.height());
        graphics.setColor(GUTTER_COLOR);
        graphics.fillRect(box.x(),box.y(),GUTTER,box.height());
        graphics.setFont(FONT);
        int selectionStart=Math.min(anchor,caret), selectionEnd=Math.max(anchor,caret);
        int lineStart=offset(rows,top,0);
        for (int i=top;i<Math.min(rows.length,top+visibleLines+1);i++) {
            int y=box.y()+(i-top)*LINE;
            graphics.setColor(ToolPaint.LIGHT);
            graphics.drawString(Integer.toString(i+1),box.x()+8,y+15);
            var lineClip=graphics.getClip();
            graphics.clipRect(box.x()+GUTTER,box.y(),box.width()-GUTTER,box.height());
            int characters=rows[i].length();
            if (focused && i==pos.line()) {
                graphics.setColor(CARET_LINE);
                graphics.fillRect(box.x()+GUTTER,y,box.width()-GUTTER,LINE);
            }
            int selectedFrom=clamp(selectionStart-lineStart,0,characters);
            int selectedUntil=clamp(selectionEnd-lineStart,0,characters);
            int x=box.x()+GUTTER;
            if (selectedFrom<selectedUntil) {
                graphics.setColor(SELECTION);
                int start=screenColumn(rows[i],selectedFrom);
                int end=screenColumn(rows[i],selectedUntil);
                graphics.fillRect(x+start,y,Math.max(1,end-start),LINE);
            }
            graphics.setColor(ToolPaint.CREAM);
            graphics.drawString(rows[i],x-(int)Math.round(left*CELL),y+15);
            if (focused && i==pos.line()) {
                int cursor=x+(int)Math.round((pos.column()-left)*CELL);
                graphics.setColor(ToolPaint.GOLD);
                if (!preedit.isEmpty()) graphics.drawString(preedit,cursor,y+15);
                graphics.fillRect(cursor,y+2,1,LINE-4);
            }
            graphics.setClip(lineClip);
            lineStart+=characters+1;
        }
        graphics.setClip(previous);
    }

    private int screenColumn(String line,int position) {
        return (int)Math.round((line.codePointCount(0,position)-left)*CELL);
    }

    private boolean replace(int start,int end,String text) {
        String next=value.substring(0,start)+text+value.substring(end);
        boolean changed=!value.equals(next);
        value=next;
        caret=anchor=start+text.length();
        reveal();
        return changed;
    }

    private void reveal() {
        var position=position(lines(),caret);
        if (position.line()<top) top=position.line();
        if (position.line()>=top+visibleLines) top=position.line()-visibleLines+1;
        if (position.column()<left) left=position.column();
        if (position.column()>=left+visibleColumns) left=position.column()-visibleColumns+1;
    }

    private String[] lines() { return value.split("\n",-1); }

    private static Position position(String[] lines,int offset) {
        int start=0;
        int line=0;
        while (line<lines.length-1 && offset>start+lines[line].length()) start+=lines[line++].length()+1;
        return new Position(line,start,lines[line].codePointCount(0,offset-start));
    }

    private static int offset(String[] lines,int line,int column) {
        int row=clamp(line,0,lines.length-1);
        int offset=0;
        for (int i=0;i<row;i++) offset+=lines[i].length()+1;
        return offset+lines[row].offsetByCodePoints(0,clamp(column,0,lines[row].codePointCount(0,lines[row].length())));
    }

    private static int clamp(int value,int minimum,int maximum) { return Math.min(Math.max(value,minimum),maximum); }

    private record Position(int line,int start,int column) {}
}
