extends SceneTree

func _initialize() -> void:
	var args := OS.get_cmdline_user_args()
	if args.size() != 1:
		quit(1)
	else:
		quit(ProjectSettings.save_custom(args[0]))
