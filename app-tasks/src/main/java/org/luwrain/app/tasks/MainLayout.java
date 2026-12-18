// SPDX-License-Identifier: BUSL-1.1
// Copyright 2012-2026 Michael Pozhidaev <msp@luwrain.org>

package org.luwrain.app.tasks;

import java.util.*;
import java.io.*;

import com.google.gson.*;

import org.luwrain.core.*;
import org.luwrain.core.events.*;
import org.luwrain.app.base.*;
import org.luwrain.controls.*;
import org.luwrain.controls.edit.*;
import org.luwrain.controls.list.*;
import org.luwrain.pim.tasks.persist.*;
import org.luwrain.app.tasks.layouts.*;

import static java.util.Objects.*;
import static org.luwrain.core.DefaultEventResponse.*;
import static org.luwrain.core.events.InputEvent.*;

public class MainLayout extends LayoutBase implements ListArea.ClickHandler<Task>
{
    public final List<Task> tasks = new ArrayList<>();
    public final ListArea<Task> tasksArea;
    public final EditArea contentEdit;
    final App app;

    private final TaskList defaultTaskList;
    private Task currentTask = null;
    private boolean hideCompleted = true;

    private final EditArea.ChangeListener contentChangeListener;

    
    MainLayout(App app, TaskList defaultTaskList)
    {
	super(app);
	this.app = app;
	this.defaultTaskList = defaultTaskList;
	final var s = app.getStrings();

	contentChangeListener = (area, lines, hotPoint) -> {
	if (currentTask == null)
	    return;
	currentTask.setContent(String.join("\n", area.getTextAsList()));
	app.persist.getTaskDAO().update(currentTask);
    };


	tasksArea = new ListArea<Task>(listParams(p -> {
		    p.name = s.tasksAreaName();
		    p.model = new ListModel<>(tasks);
		    p.appearance = new TaskListAppearance(getControlContext());
		    p.clickHandler = this;
		}));

	contentEdit = new EditArea(editParams(p -> {
		    p.name = s.taskContentAreaName();
		    p.changeListeners = List.of(contentChangeListener);
		}));

	setPropertiesHandler(tasksArea, a -> {
	final var t = tasksArea.selected();
	if (t == null)
	    return null;
	return new TaskPropertiesLayout(app, t, getReturnAction());
    });

	final var tasksActions = actions(
					 actCreateTask(), actDeleteTask(),
					 actCloseTask(), actReopenTask(),
					 actHideCompleted(), actShowCompleted(),
					 actSaveToJson()
	    );

	setAreaLayout(AreaLayout.LEFT_RIGHT, tasksArea, tasksActions, contentEdit, null);
	loadTasks();
    }

    void onActivateTask(Task task)
    {
		currentTask = task;
	loadTaskContent(task);

    }

    void onDeactivateTask()
    {
    }

    @Override public boolean onListClick(ListArea<Task> area, int index, Task task)
    {
	if (task == null)
	    return false;
	onActivateTask(task);
	setActiveArea(contentEdit);
	return true;
    }

    ActionInfo actCreateTask()
    {
	return action("create", app.getStrings().create(), new InputEvent(Special.INSERT), () -> {
	final var title = app.conv.newTaskTitle();
	if (title == null || title.isEmpty())
	    return true;
	final var task = new Task();
	task.setTitle(title);
	task.setStatus(Task.Status.NEW);
	task.setPriority(Task.Priority.NORMAL);
	task.setCreatedTimestamp(System.currentTimeMillis());
	app.persist.getTaskDAO().add(defaultTaskList, task);
	loadTasks();
	app.getLuwrain().playSound(Sounds.DONE);
	return true;
	    });
    }

    ActionInfo actDeleteTask()
    {
	return action("delete", app.getStrings().delete(), new InputEvent(Special.DELETE), () -> {
	final var selected = tasksArea.selected();
	if (selected == null)
	    return false;
	final var title = requireNonNullElse(selected.getTitle(), "");
	if (!app.conv.confirmDeleteTask(title))
	    return true;
	app.persist.getTaskDAO().delete(defaultTaskList, selected);
	if (currentTask == selected)
	{
	    currentTask = null;
	    clearTaskContent();
	}
	loadTasks();
	app.getLuwrain().playSound(Sounds.DONE);
	return true;
	    });
    }

    ActionInfo actCloseTask()
    {
	return action("close", app.getStrings().closeTask(), new InputEvent(Special.F2), () -> {
	final var selected = tasksArea.selected();
	if (selected == null)
	    return false;
	selected.setStatus(Task.Status.DONE);
	selected.setCompletedTimestamp(new Date().getTime());
	app.persist.getTaskDAO().update(selected);
	loadTasks();
	app.getLuwrain().playSound(Sounds.DONE);
	return true;
	    });
    }

    ActionInfo actReopenTask()
    {
	return action("reopen", app.getStrings().reopenTask(), new InputEvent(Special.F3), () -> {
	final var selected = tasksArea.selected();
	if (selected == null)
	    return false;
	selected.setStatus(Task.Status.NEW);
	app.persist.getTaskDAO().update(selected);
	loadTasks();
	app.getLuwrain().playSound(Sounds.DONE);
	return true;
	    });
    }

    ActionInfo actHideCompleted()
    {
	return action("hide-completed", app.getStrings().hideCompleted(), new InputEvent(Special.F4), () -> {
	hideCompleted = true;
	loadTasks();
	return true;
	    });
    }

    ActionInfo actShowCompleted()
    {
	return action("show-completed", app.getStrings().showCompleted(), new InputEvent(Special.F5), () -> {
	hideCompleted = false;
	loadTasks();
	return true;
	    });
    }

    ActionInfo actSaveToJson()
    {
	return action("save-json", app.getStrings().saveToJson(), new InputEvent(Special.F6), () -> {
	final var path = app.conv.saveToJsonPath();
	if (path == null || path.isEmpty())
	    return true;
	if (!saveTasksToJson(path))
	{
	    app.message(app.getStrings().saveToJsonError(), Luwrain.MessageType.ERROR);
	    return true;
	}
	app.getLuwrain().playSound(Sounds.DONE);
	return true;
	    });
    }

    private boolean saveTasksToJson(String path)
    {
	final Gson gson = new GsonBuilder().setPrettyPrinting().create();
	try (final var writer = new FileWriter(new File(path)))
	{
	    gson.toJson(tasks, writer);
	    return true;
	}
	catch(IOException e)
	{
	    return false;
	}
    }

    void loadTasks()
    {
	tasks.clear();
	final var loaded = app.persist.getTaskDAO().load(defaultTaskList);
	if (loaded != null)
	{
	    for (final var t: loaded)
		if (!hideCompleted || t.getStatus() != Task.Status.DONE)
		    tasks.add(t);
	}
	Collections.sort(tasks, (v1, v2) -> {
		final int s1, s2;
		switch(requireNonNullElse(v1.getStatus(), Task.Status.NEW))
		{
		case NEW: s1 = 0; break;
		case IN_PROGRESS: s1 = 1; break;
		case DONE :s1 = 2; break;
		case CANCELLED: s1 = 2; break;
		default:
		    s1 = 0;
		    		}
				switch(requireNonNullElse(v2.getStatus(), Task.Status.NEW))
		{
		case NEW: s2 = 0; break;
		case IN_PROGRESS: s2 = 1; break;
		case DONE :s2 = 2; break;
		case CANCELLED: s2 = 2; break;
		default:
		    s2 = 0;
		    		}
				final int p1, p2;
				switch(requireNonNullElse(v1.getPriority(), Task.Priority.NORMAL))
				{
				case LOW: p1 = 0; break;
				case NORMAL: p1 = 1; break;
				case HIGH: p1 = 2; break;
				case URGENT: p1 = 3; break;
				default:
				    p1 = 0;
				}
								switch(requireNonNullElse(v2.getPriority(), Task.Priority.NORMAL))
				{
				case LOW: p2 = 0; break;
				case NORMAL: p2 = 1; break;
				case HIGH: p2 = 2; break;
				case URGENT: p2 = 3; break;
				default:
				    p2 = 0;
				}
								if (s1 < s2)
								    return -1;
								if (s1 > s2)
								    return 1;
								if (p1 < p2)
								    return 1;
								if (p1 > p2)
								    return -1;
								final long t1, t2;
								if (p1 != 2)
								{
								    t1 = v1.getDueTimestamp();
								    								    t2 = v2.getDueTimestamp();
								} else
								{
								    t1 = v1.getCompletedTimestamp();
								    								    t2 = v2.getCompletedTimestamp();
								}
								if (t1 < t2)
								    return -1;
								if (t1 > t2)
								    return 1;
		return 0;
	    });
	tasksArea.refresh();
    }

    private void loadTaskContent(Task task)
    {
	final String content = task.getContent();
	final String[] lines = content != null?content.split("\n", -1):new String[]{""};
	contentEdit.update((mutableLines, hotPoint) -> {
		mutableLines.setLines(lines);
		hotPoint.setHotPointX(0);
		hotPoint.setHotPointY(0);
		return false;
	    });
	contentEdit.refresh();
    }

    private void clearTaskContent()
    {
	contentEdit.update((mutableLines, hotPoint) -> {
		mutableLines.setLines(new String[]{""});
		hotPoint.setHotPointX(0);
		hotPoint.setHotPointY(0);
		return false;
	    });
	contentEdit.refresh();
    }

    final class TaskListAppearance extends AbstractAppearance<Task>
    {
	TaskListAppearance(ControlContext context)
	{
	    super();
	}

	@Override public void announceItem(Task task, Set<Flags> flags)
	{
	    final var title = requireNonNullElse(task.getTitle(), "");
	    if (task.getPriority() == Task.Priority.URGENT)
		app.setEventResponse(listItem(Sounds.ATTENTION, title, Suggestions.CLICKABLE_LIST_ITEM)); else
	    app.setEventResponse(listItem(title));
	}

	@Override public String getScreenAppearance(Task task, Set<Flags> flags)
	{
	    return requireNonNullElse(task.getTitle(), "");
	}
    }
}

